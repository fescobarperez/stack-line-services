package com.erp_maya.sequence.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.sequence.domain.DocumentSequence;
import com.erp_maya.sequence.repository.DocumentSequenceRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.function.Predicate;

/**
 * Numeración correlativa de documentos.
 *
 * Antes de esto no había ninguna: SaleService ponía "T-" + epochMillis, que ni
 * es correlativo ni es legible ni sirve para buscar. Sirve para recibos,
 * facturas y las notas de crédito y débito cuando se expongan.
 */
@Singleton
public class DocumentSequenceService {

    /** Documentos con prefijo propio. El de las compras y las transferencias lo elige la empresa en Configuración. */
    public enum Numbered {
        PURCHASE_ORDER("OC", "seq.oc_prefix"),
        TRANSFER("TR", "seq.transfer_prefix"),
        FIXED_ASSET("AF", "seq.asset_prefix");

        private final String type;
        private final String settingKey;

        Numbered(String type, String settingKey) {
            this.type = type;
            this.settingKey = settingKey;
        }

        /** Con que empieza el número: lo que escribió la empresa, con un guion, o el de siempre. */
        String prefix(String guardado) {
            String limpio = guardado == null ? "" : guardado.trim().toUpperCase();
            // La columna es de 12 y el guion ocupa uno.
            limpio = limpio.substring(0, Math.min(11, limpio.length())).replaceAll("-+$", "");
            return (limpio.isEmpty() ? type : limpio) + "-";
        }
    }

    private final DocumentSequenceRepository sequences;
    private final CompanySettingRepository settings;
    private final TenantContext tenant;

    public DocumentSequenceService(DocumentSequenceRepository sequences, CompanySettingRepository settings,
                                   TenantContext tenant) {
        this.sequences = sequences;
        this.settings = settings;
        this.tenant = tenant;
    }

    /**
     * El siguiente número de un documento con prefijo propio. Cambiar el prefijo
     * no reinicia la cuenta: después de OC-000012 sigue ORD-000013.
     *
     * @param usado si ese número ya lo tiene otro documento (uno que se escribió a
     *              mano o que vino de otro sistema): se salta
     */
    @Transactional
    public String next(Numbered doc, Predicate<String> usado) {
        String prefijo = doc.prefix(settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), doc.settingKey)
                .map(CompanySetting::getSettingValue).orElse(null));
        String numero;
        do {
            numero = next(doc.type, "A", prefijo);
        } while (usado.test(numero));
        return numero;
    }

    /**
     * Entrega el siguiente número y lo consume. Debe correr dentro de la misma
     * transacción que el documento: si el documento falla, el correlativo se
     * devuelve con el rollback y no queda un hueco en la numeración.
     *
     * Si no hay serie configurada se crea al vuelo. Es preferible a reventar:
     * un tipo de documento nuevo no debería exigir tocar la base antes de
     * poder emitirlo.
     */
    @Transactional
    public String next(String docType, String series) {
        return next(docType, series, null);
    }

    private String next(String docType, String series, String prefijo) {
        Long companyId = tenant.getCompanyId();
        String s = series != null && !series.isBlank() ? series : "A";

        DocumentSequence seq = sequences.lockFor(companyId, docType, s).orElseGet(() -> {
            DocumentSequence fresh = new DocumentSequence();
            fresh.setCompanyId(companyId);
            fresh.setDocType(docType);
            fresh.setSeries(s);
            fresh.setPrefix(docType.substring(0, Math.min(3, docType.length())).toUpperCase() + "-");
            fresh.setNextNumber(1L);
            return sequences.save(fresh);
        });

        long number = seq.getNextNumber();
        seq.setNextNumber(number + 1);
        if (prefijo != null) seq.setPrefix(prefijo);
        sequences.update(seq);

        int pad = seq.getPadding() != null ? seq.getPadding() : 6;
        return seq.getPrefix() + String.format("%0" + pad + "d", number);
    }
}
