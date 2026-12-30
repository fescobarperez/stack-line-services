package com.erp_maya.invoice.service;

import com.erp_maya.invoice.InvoiceColor;
import com.erp_maya.invoice.InvoiceIssuer;
import com.erp_maya.invoice.InvoiceLook;
import com.erp_maya.invoice.InvoiceOptions;
import com.erp_maya.invoice.InvoiceStyle;
import com.erp_maya.invoice.domain.CompanyInvoiceAssignment;
import com.erp_maya.invoice.domain.CompanyInvoiceLogo;
import com.erp_maya.invoice.domain.CompanyInvoiceLook;
import com.erp_maya.invoice.domain.InvoiceDesign;
import com.erp_maya.invoice.domain.InvoiceDesignVersion;
import com.erp_maya.invoice.repository.CompanyInvoiceAssignmentRepository;
import com.erp_maya.invoice.repository.CompanyInvoiceLogoRepository;
import com.erp_maya.invoice.repository.CompanyInvoiceLookRepository;
import com.erp_maya.invoice.repository.InvoiceDesignRepository;
import com.erp_maya.invoice.repository.InvoiceDesignVersionRepository;
import com.erp_maya.pos.domain.Sale;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

/**
 * Con qué se imprime cada factura. Se decide una sola vez, al emitirla: elegir otro diseño, publicar
 * una versión, cambiar el logo o mudarse aplica a las que vienen.
 */
@Singleton
public class InvoiceLooks {

    private static final String COLOR = "brand.primary_color";

    private final CompanyInvoiceLookRepository looks;
    private final CompanyInvoiceLogoRepository imagenes;
    private final CompanyInvoiceAssignmentRepository asignaciones;
    private final InvoiceDesignRepository disenos;
    private final InvoiceDesignVersionRepository versiones;
    private final InvoiceIssuers emisores;
    private final InvoiceLogos logos;

    public InvoiceLooks(CompanyInvoiceLookRepository looks, CompanyInvoiceLogoRepository imagenes,
                        CompanyInvoiceAssignmentRepository asignaciones, InvoiceDesignRepository disenos,
                        InvoiceDesignVersionRepository versiones, InvoiceIssuers emisores, InvoiceLogos logos) {
        this.looks = looks;
        this.imagenes = imagenes;
        this.asignaciones = asignaciones;
        this.disenos = disenos;
        this.versiones = versiones;
        this.emisores = emisores;
        this.logos = logos;
    }

    /** El que le toca hoy a un documento por emitir, según su área. Lo pide quien lo guarda, en su misma transacción. */
    @Transactional
    public Long paraEmitir(Sale documento) {
        Long companyId = documento.getCompanyId();
        CompanyInvoiceAssignment suya = asignaciones.findByCompanyIdAndArea(companyId, documento.getOrigin()).orElse(null);
        InvoiceDesignVersion version = vigente(suya == null ? null : suya.getDesignId());
        InvoiceOptions o = version.style().options();
        CompanyInvoiceLook nuevo = CompanyInvoiceLook.of(companyId, version.getId(), o.logo() ? logos.paraVender(companyId) : null,
                o.companyColor() ? color(companyId) : null, suya == null ? null : suya.getFooter(),
                emisores.actual(companyId, documento.getBranch()));
        // Si dos cajas estrenan el mismo a la vez quedan dos filas iguales, y no pasa nada.
        return looks.findByCompanyIdAndDesignVersionId(companyId, version.getId()).stream().filter(nuevo::igualA).findFirst()
                .orElseGet(() -> looks.save(nuevo)).getId();
    }

    /** Con el que salió una factura; el estándar si no lo tiene anotado. */
    @Transactional
    public InvoiceLook deLaVenta(Long saleId, Long companyId) {
        return looks.findBySale(saleId, companyId).map(this::paraDibujar).orElse(InvoiceLook.STANDARD);
    }

    /** Quién la emitió, como va impreso; nulo si no lo tiene anotado. */
    @Transactional
    public @Nullable InvoiceIssuer emisor(@Nullable Long lookId) {
        return lookId == null ? null : looks.findById(lookId).map(CompanyInvoiceLook::issuer).orElse(null);
    }

    /** La última versión publicada de un diseño; sin diseño, la del estándar, que está siempre. */
    InvoiceDesignVersion vigente(@Nullable Long designId) {
        Long id = designId != null ? designId : disenos.findByStandardTrue().map(InvoiceDesign::getId).orElseThrow();
        return versiones.findFirstByDesignIdOrderByVersionDesc(id).orElseThrow();
    }

    /** El de la marca, si está bien escrito. */
    @Nullable String color(Long companyId) {
        String c = emisores.ajuste(companyId, COLOR);
        return InvoiceColor.valido(c) ? c : null;
    }

    private InvoiceLook paraDibujar(CompanyInvoiceLook l) {
        InvoiceStyle estilo = versiones.findById(l.getDesignVersionId()).orElseThrow().style();
        InvoiceLook.Logo logo = l.getLogoId() == null ? null
                : imagenes.findById(l.getLogoId()).map(CompanyInvoiceLogo::paraElPapel).orElse(null);
        return new InvoiceLook(estilo, logo, l.getColor(), l.getFooter());
    }
}
