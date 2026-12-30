package com.erp_maya.invoice.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.invoice.InvoiceLook;
import com.erp_maya.invoice.InvoiceSamples;
import com.erp_maya.invoice.InvoiceStyle;
import com.erp_maya.invoice.domain.CompanyInvoiceAssignment;
import com.erp_maya.invoice.domain.CompanyInvoiceDesign;
import com.erp_maya.invoice.domain.InvoiceDesign;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Area;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Design;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Preview;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.View;
import com.erp_maya.invoice.repository.CompanyInvoiceAssignmentRepository;
import com.erp_maya.invoice.repository.CompanyInvoiceDesignRepository;
import com.erp_maya.invoice.repository.InvoiceDesignRepository;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.SaleOrigin;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * La empresa elige con qué diseño salen las facturas nuevas de cada área, entre los que la consola
 * le habilitó. Las ya emitidas no se tocan: cada una guarda el suyo ({@link InvoiceLooks}).
 */
@Singleton
public class CompanyInvoiceDesignService {

    static final int MAXIMO_PIE = 400;
    /** El módulo del plan que trae cada área, en el orden de la pantalla. */
    private static final Map<String, String> MODULOS = modulos();

    private final InvoiceDesignRepository disenos;
    private final CompanyInvoiceDesignRepository habilitados;
    private final CompanyInvoiceAssignmentRepository asignaciones;
    private final BranchRepository sucursales;
    private final SubscriptionService planes;
    private final InvoiceLooks looks;
    private final InvoiceLogos logos;
    private final InvoiceIssuers emisores;
    private final TenantContext tenant;

    public CompanyInvoiceDesignService(InvoiceDesignRepository disenos, CompanyInvoiceDesignRepository habilitados,
                                       CompanyInvoiceAssignmentRepository asignaciones, BranchRepository sucursales,
                                       SubscriptionService planes, InvoiceLooks looks, InvoiceLogos logos,
                                       InvoiceIssuers emisores, TenantContext tenant) {
        this.disenos = disenos;
        this.habilitados = habilitados;
        this.asignaciones = asignaciones;
        this.sucursales = sucursales;
        this.planes = planes;
        this.looks = looks;
        this.logos = logos;
        this.emisores = emisores;
        this.tenant = tenant;
    }

    private static Map<String, String> modulos() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(SaleOrigin.POS, "pos");
        m.put(SaleOrigin.SALUD, "salud");
        m.put(SaleOrigin.PROYECTOS, "quotes");
        return m;
    }

    @Transactional
    public View get() {
        Long companyId = tenant.getCompanyId();
        Map<String, CompanyInvoiceAssignment> suyas = asignaciones.findByCompanyId(companyId).stream()
                .collect(Collectors.toMap(CompanyInvoiceAssignment::getArea, Function.identity()));
        return new View(areas(companyId).stream().map(a -> {
            CompanyInvoiceAssignment s = suyas.get(a);
            return new Area(a, s == null ? null : s.getDesignId(), s == null ? null : s.getFooter());
        }).toList(), disponibles(companyId).stream().map(d -> {
            InvoiceStyle publicado = looks.vigente(d.getId()).style();
            return new Design(d.getId(), d.getName(), publicado.paper(), d.isStandard(), publicado.options().logo());
        }).toList());
    }

    /** Las áreas que no vengan se quedan como estaban. */
    @Transactional
    public View save(List<Area> areas, String quien) {
        Long companyId = tenant.getCompanyId();
        List<String> suyas = areas(companyId);
        for (Area a : areas) {
            if (!suyas.contains(a.area())) throw new IllegalStateException("Una de esas áreas no está en el plan de tu empresa. Recarga la página.");
            Long diseno = a.designId() == null || diseno(companyId, a.designId()).isStandard() ? null : a.designId();
            CompanyInvoiceAssignment fila = asignaciones.findByCompanyIdAndArea(companyId, a.area())
                    .orElseGet(() -> CompanyInvoiceAssignment.of(companyId, a.area()));
            fila.setDesignId(diseno);
            fila.setFooter(pie(a.footer()));
            fila.setUpdatedBy(quien);
            if (fila.getId() == null) asignaciones.save(fila);
            else asignaciones.update(fila);
        }
        asignaciones.flush();
        return get();
    }

    /** Una venta inventada con el diseño, el logo, el color y los datos de la empresa. No guarda la elección. */
    public Preview preview(@Nullable Long designId, @Nullable String footer) {
        Long companyId = tenant.getCompanyId();
        InvoiceStyle estilo = looks.vigente(designId == null ? null : diseno(companyId, designId).getId()).style();
        // Fuera de una transacción: puede tener que bajar el logo.
        InvoiceLogos.Actual logo = estilo.options().logo() ? logos.actual(companyId) : null;
        InvoiceLook look = new InvoiceLook(estilo, logo == null || logo.logo() == null ? null : logo.logo().paraElPapel(),
                looks.color(companyId), pie(footer));
        Branch primera = sucursales.findByCompanyId(companyId).stream().min(Comparator.comparing(Branch::getId)).orElse(null);
        return new Preview(InvoiceSamples.html(look, emisores.actual(companyId, primera)), estilo.paper(), logo == null ? null : logo.state());
    }

    private List<String> areas(Long companyId) {
        List<String> plan = planes.modules(companyId);
        return MODULOS.entrySet().stream().filter(e -> plan.contains(e.getValue())).map(Map.Entry::getKey).toList();
    }

    /** El estándar y los que tiene habilitados, aunque ya se hayan retirado del catálogo. */
    private List<InvoiceDesign> disponibles(Long companyId) {
        List<InvoiceDesign> l = new ArrayList<>();
        disenos.findByStandardTrue().ifPresent(l::add);
        List<Long> suyos = habilitados.findByCompanyId(companyId).stream().map(CompanyInvoiceDesign::getDesignId).toList();
        if (!suyos.isEmpty()) {
            disenos.findByIdIn(suyos).stream().sorted(Comparator.comparing(InvoiceDesign::getName, String.CASE_INSENSITIVE_ORDER)).forEach(l::add);
        }
        return l;
    }

    private InvoiceDesign diseno(Long companyId, Long id) {
        InvoiceDesign d = disenos.findById(id).orElseThrow(() -> new ResourceNotFoundException("Ese diseño de factura no existe"));
        if (!d.isStandard() && habilitados.findByCompanyIdAndDesignId(companyId, id).isEmpty()) {
            throw new IllegalStateException("Tu empresa ya no tiene habilitado ese diseño de factura. Elige otro.");
        }
        return d;
    }

    /** Texto simple con sus saltos de línea: lo que no se imprime rompería el PDF. */
    static @Nullable String pie(@Nullable String texto) {
        if (texto == null) return null;
        String limpio = texto.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}\\p{Cs}&&[^\\n]]", "").strip();
        if (limpio.length() > MAXIMO_PIE) throw new IllegalStateException("El texto al pie lleva como máximo " + MAXIMO_PIE + " caracteres.");
        return limpio.isEmpty() ? null : limpio;
    }
}
