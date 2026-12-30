package com.erp_maya.platform.service;

import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.invoice.InvoiceColor;
import com.erp_maya.invoice.InvoiceSamples;
import com.erp_maya.invoice.InvoiceStyle;
import com.erp_maya.invoice.domain.CompanyInvoiceAssignment;
import com.erp_maya.invoice.domain.CompanyInvoiceDesign;
import com.erp_maya.invoice.domain.InvoiceDesign;
import com.erp_maya.invoice.domain.InvoiceDesignVersion;
import com.erp_maya.invoice.repository.CompanyInvoiceAssignmentRepository;
import com.erp_maya.invoice.repository.CompanyInvoiceDesignRepository;
import com.erp_maya.invoice.repository.InvoiceDesignRepository;
import com.erp_maya.invoice.repository.InvoiceDesignVersionRepository;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CatalogView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CompanyDesignView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CompanyDesignsView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CompanyRef;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.EnableIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.PreviewIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.PreviewView;
import com.erp_maya.platform.security.PlatformException;
import com.erp_maya.pos.domain.SaleOrigin;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * El catálogo de diseños de factura y cuáles puede usar cada empresa. Con cuál sale cada área lo
 * elige la empresa en su ERP. Nada de lo que se hace aquí cambia una factura ya emitida.
 */
@Singleton
public class PlatformInvoiceDesignService {

    private static final int MAXIMO_NOMBRE = 80;
    private static final Map<String, String> AREAS = Map.of(
            SaleOrigin.POS, "Punto de venta", SaleOrigin.SALUD, "Salud", SaleOrigin.PROYECTOS, "Proyectos");
    private static final Comparator<InvoiceDesign> ORDEN = Comparator.comparing((InvoiceDesign d) -> !d.isStandard())
            .thenComparing(InvoiceDesign::getName, String.CASE_INSENSITIVE_ORDER);

    private final InvoiceDesignRepository disenos;
    private final InvoiceDesignVersionRepository versiones;
    private final CompanyInvoiceDesignRepository habilitados;
    private final CompanyInvoiceAssignmentRepository asignaciones;
    private final CompanyRepository empresas;

    public PlatformInvoiceDesignService(InvoiceDesignRepository disenos, InvoiceDesignVersionRepository versiones,
                                        CompanyInvoiceDesignRepository habilitados,
                                        CompanyInvoiceAssignmentRepository asignaciones, CompanyRepository empresas) {
        this.disenos = disenos;
        this.versiones = versiones;
        this.habilitados = habilitados;
        this.asignaciones = asignaciones;
        this.empresas = empresas;
    }

    // ── Catálogo ──

    @Transactional
    public CatalogView catalog() {
        Map<Long, InvoiceDesignVersion> publicadas = publicadas();
        return new CatalogView(disenos.findAll().stream().sorted(ORDEN)
                .map(d -> vista(d, publicadas.get(d.getId()))).toList(), InvoiceStyle.BASES);
    }

    @Transactional
    public DesignView get(Long id) {
        return vista(diseno(id));
    }

    @Transactional
    public DesignView create(DesignIn in, String operador) {
        return guardar(new InvoiceDesign(), in, operador);
    }

    /** Guarda el borrador. Lo que se imprime no cambia hasta publicarlo. */
    @Transactional
    public DesignView update(Long id, DesignIn in, String operador) {
        InvoiceDesign d = editable(id);
        if (in.companyId() != null && habilitados.countByDesignIdAndCompanyIdNotEqual(id, in.companyId()) > 0) {
            throw PlatformException.conflict("DESIGN_IN_USE", "Otra empresa ya lo tiene habilitado: no puede quedar solo para una",
                    Map.of("companyId", "Otra empresa ya lo tiene habilitado"));
        }
        return guardar(d, in, operador);
    }

    @Transactional
    public DesignView duplicate(Long id, String operador) {
        InvoiceDesign original = diseno(id);
        InvoiceDesign copia = new InvoiceDesign();
        copia.setName(nombreDeCopia(original.getName()));
        copia.setCompanyId(original.getCompanyId());
        copia.apply(original.style());
        copia.setUpdatedBy(operador);
        return vista(disenos.save(copia), null);
    }

    /** Lo guardado pasa a ser lo que se imprime en las facturas nuevas. Sin cambios no hace otra versión. */
    @Transactional
    public DesignView publish(Long id, String operador) {
        InvoiceDesign d = editable(id);
        InvoiceDesignVersion ultima = ultima(id);
        if (ultima == null || !ultima.style().equals(d.style())) {
            versiones.save(InvoiceDesignVersion.of(d, ultima == null ? 1 : ultima.getVersion() + 1, operador));
        }
        return estado(d, InvoiceDesign.PUBLISHED, operador);
    }

    @Transactional
    public DesignView retire(Long id, String operador) {
        return estado(editable(id), InvoiceDesign.RETIRED, operador);
    }

    /** Solo lo que nunca se publicó: con lo demás puede haber facturas emitidas. */
    @Transactional
    public void delete(Long id) {
        InvoiceDesign d = editable(id);
        if (ultima(id) != null) {
            throw PlatformException.conflict("DESIGN_PUBLISHED", "Ya se publicó: puede haber facturas emitidas con él. Retíralo en vez de eliminarlo.", null);
        }
        disenos.delete(d);
    }

    public PreviewView preview(PreviewIn in) {
        Map<String, String> f = new LinkedHashMap<>();
        validar(in.style(), f);
        String caso = in.sample() == null ? InvoiceSamples.NORMAL : in.sample();
        if (!InvoiceSamples.ALL.contains(caso)) f.put("sample", "Esa venta de ejemplo no existe");
        if (!f.isEmpty()) throw PlatformException.validation(f);
        return new PreviewView(InvoiceSamples.html(in.style(), caso));
    }

    private DesignView guardar(InvoiceDesign d, DesignIn in, String operador) {
        Map<String, String> f = new LinkedHashMap<>();
        String nombre = in.name() == null ? "" : in.name().trim();
        if (nombre.isEmpty()) f.put("name", "Es obligatorio");
        else if (nombre.length() > MAXIMO_NOMBRE) f.put("name", "Máximo " + MAXIMO_NOMBRE + " caracteres");
        if (in.companyId() != null && !empresas.existsById(in.companyId())) f.put("companyId", "Esa empresa no existe");
        validar(in.style(), f);
        if (!f.isEmpty()) throw PlatformException.validation(f);
        if (disenos.findByNameIgnoringCase(nombre).filter(otro -> !otro.getId().equals(d.getId())).isPresent()) {
            throw PlatformException.conflict("DESIGN_TAKEN", "Ya hay un diseño con ese nombre", Map.of("name", "Ya hay un diseño con ese nombre"));
        }
        d.setName(nombre);
        d.setCompanyId(in.companyId());
        d.apply(in.style());
        d.setUpdatedBy(operador);
        return vista(d.getId() == null ? disenos.save(d) : disenos.update(d));
    }

    private static void validar(@Nullable InvoiceStyle s, Map<String, String> f) {
        if (s == null || s.options() == null) {
            f.put("style", "Falta el diseño");
            return;
        }
        List<String> bases = s.paper() == null ? null : InvoiceStyle.BASES.get(s.paper());
        if (bases == null) f.put("style.paper", "Elige un papel de la lista");
        else if (!bases.contains(s.base())) f.put("style.base", "Esa base no existe para este papel");
        if (!InvoiceColor.valido(s.options().color())) f.put("style.options.color", "Un color como #1d6b57");
        if (s.options().voidMark() != null && !s.options().voidMark().valido()) f.put("style.options.voidMark", "«ANULADA» quedaría fuera del papel");
    }

    private DesignView estado(InvoiceDesign d, String estado, String operador) {
        d.setStatus(estado);
        d.setUpdatedBy(operador);
        return vista(disenos.update(d));
    }

    private String nombreDeCopia(String nombre) {
        String base = "Copia de " + nombre;
        if (base.length() > MAXIMO_NOMBRE - 4) base = base.substring(0, MAXIMO_NOMBRE - 4).trim();
        String candidato = base;
        for (int n = 2; disenos.findByNameIgnoringCase(candidato).isPresent(); n++) candidato = base + " " + n;
        return candidato;
    }

    // ── Por empresa ──

    /** Los que se le pueden habilitar y los que ya tiene, aunque después se hayan retirado. */
    @Transactional
    public CompanyDesignsView companyDesigns(Long companyId) {
        empresa(companyId);
        Map<Long, InvoiceDesignVersion> publicadas = publicadas();
        List<Long> suyos = habilitados.findByCompanyId(companyId).stream().map(CompanyInvoiceDesign::getDesignId).toList();
        Map<Long, List<String>> uso = asignaciones.findByCompanyIdAndDesignIdIsNotNull(companyId).stream()
                .collect(Collectors.groupingBy(CompanyInvoiceAssignment::getDesignId,
                        Collectors.mapping(CompanyInvoiceAssignment::getArea, Collectors.toList())));
        return new CompanyDesignsView(companyId, disenos.findAll().stream()
                .filter(d -> suyos.contains(d.getId()) || disponible(d, companyId))
                .sorted(ORDEN)
                .map(d -> new CompanyDesignView(d.getId(), d.getName(), d.getStatus(), d.isStandard(), d.getCompanyId() != null,
                        publicadas.get(d.getId()).style(), publicadas.get(d.getId()).getVersion(),
                        d.isStandard() || suyos.contains(d.getId()), uso.getOrDefault(d.getId(), List.of())))
                .toList());
    }

    @Transactional
    public CompanyDesignsView enable(Long companyId, Long designId, EnableIn in, String operador) {
        empresa(companyId);
        InvoiceDesign d = editable(designId);
        CompanyInvoiceDesign suyo = habilitados.findByCompanyIdAndDesignId(companyId, designId).orElse(null);
        if (in.enabled() && suyo == null) {
            if (!disponible(d, companyId)) {
                throw PlatformException.conflict("DESIGN_NOT_AVAILABLE", InvoiceDesign.PUBLISHED.equals(d.getStatus())
                        ? "Ese diseño es de otra empresa" : "Solo se habilita un diseño publicado", null);
            }
            habilitados.save(CompanyInvoiceDesign.of(companyId, designId, operador));
        } else if (!in.enabled() && suyo != null) {
            quitar(companyId, suyo, Boolean.TRUE.equals(in.confirm()), operador);
        }
        habilitados.flush();
        return companyDesigns(companyId);
    }

    /** Las áreas que lo usan se quedan sin diseño, que es el estándar, y conservan su texto al pie. */
    private void quitar(Long companyId, CompanyInvoiceDesign suyo, boolean confirmado, String operador) {
        List<CompanyInvoiceAssignment> uso = asignaciones.findByCompanyIdAndDesignIdIsNotNull(companyId).stream()
                .filter(a -> a.getDesignId().equals(suyo.getDesignId())).toList();
        if (!uso.isEmpty() && !confirmado) {
            throw PlatformException.conflict("DESIGN_IN_USE", "Lo usa en " + uso.stream().map(a -> AREAS.get(a.getArea()))
                    .sorted().collect(Collectors.joining(", ")) + ": confirma que vuelve al Rollo estándar", null);
        }
        for (CompanyInvoiceAssignment a : uso) {
            a.setDesignId(null);
            a.setUpdatedBy(operador);
            asignaciones.update(a);
        }
        asignaciones.flush();
        habilitados.delete(suyo);
    }

    private static boolean disponible(InvoiceDesign d, Long companyId) {
        return InvoiceDesign.PUBLISHED.equals(d.getStatus()) && (d.getCompanyId() == null || d.getCompanyId().equals(companyId));
    }

    // ── Apoyo ──

    private DesignView vista(InvoiceDesign d) { return vista(d, ultima(d.getId())); }

    private DesignView vista(InvoiceDesign d, @Nullable InvoiceDesignVersion publicada) {
        CompanyRef suya = d.getCompanyId() == null ? null : empresas.findById(d.getCompanyId())
                .map(e -> new CompanyRef(e.getId(), e.getName())).orElse(null);
        return new DesignView(d.getId(), d.getName(), d.getStatus(), d.isStandard(), suya, d.style(),
                publicada == null ? null : publicada.getVersion(), publicada != null && !publicada.style().equals(d.style()),
                habilitados.countByDesignId(d.getId()), d.getUpdatedBy(), d.getUpdatedAt(),
                InvoiceSamples.html(d.style(), InvoiceSamples.NORMAL));
    }

    private Map<Long, InvoiceDesignVersion> publicadas() {
        return versiones.findLatest().stream().collect(Collectors.toMap(InvoiceDesignVersion::getDesignId, Function.identity()));
    }

    private @Nullable InvoiceDesignVersion ultima(Long designId) {
        return designId == null ? null : versiones.findFirstByDesignIdOrderByVersionDesc(designId).orElse(null);
    }

    private InvoiceDesign diseno(Long id) {
        return disenos.findById(id).orElseThrow(() -> PlatformException.notFound("El diseño no existe"));
    }

    private InvoiceDesign editable(Long id) {
        InvoiceDesign d = diseno(id);
        if (d.isStandard()) {
            throw PlatformException.conflict("STANDARD_DESIGN", "El «" + d.getName() + "» lo tienen todas las empresas y no se cambia. Puedes duplicarlo.", null);
        }
        return d;
    }

    private Company empresa(Long id) {
        return empresas.findById(id).orElseThrow(() -> PlatformException.notFound("La empresa no existe"));
    }
}
