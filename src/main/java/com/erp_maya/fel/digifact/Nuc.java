package com.erp_maya.fel.digifact;

import com.erp_maya.fel.service.Dte;
import com.erp_maya.fel.service.DteRules;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Un DTE en el formato JSON de Digifact («NUC»):
 * https://documentacion.digifact.com/gt/nuc/json
 *
 * Distingue mayúsculas, y «AdditionlInfo» y «AditionalInfo» se escriben así, con
 * esas faltas. Solo régimen general del IVA: los demás usan otros tipos de documento.
 */
final class Nuc {

    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    private Nuc() {}

    static Map<String, Object> de(Dte d) {
        Dte.Emisor e = d.emisor();
        List<Object> frases = new ArrayList<>();
        for (int i = 0; i < e.frases().size(); i++) {
            // «Data» agrupa el tipo de cada frase con su escenario.
            String grupo = String.valueOf(i + 1);
            frases.add(dato("TipoFrase", String.valueOf(e.frases().get(i).tipo()), grupo));
            frases.add(dato("Escenario", String.valueOf(e.frases().get(i).escenario()), grupo));
        }
        Map<String, Object> receptor = mapa("TaxID", d.receptor().id());
        if (d.receptor().dpi()) receptor.put("TaxIDType", "CUI");
        receptor.put("Name", d.receptor().nombre());
        receptor.put("AddressInfo", direccion(new Dte.Direccion("CIUDAD", "01001", "Guatemala", "Guatemala")));

        List<Object> renglones = new ArrayList<>();
        BigDecimal iva = BigDecimal.ZERO;
        for (int i = 0; i < d.renglones().size(); i++) {
            Dte.Renglon r = d.renglones().get(i);
            BigDecimal base = DteRules.base(r.total());
            BigDecimal impuesto = r.total().subtract(base);
            iva = iva.add(impuesto);
            renglones.add(renglon(i + 1, r, base, impuesto));
        }

        List<Object> adicional = new ArrayList<>();
        if (d.origen() != null) adicional.add(referencia(d.tipo(), d.origen()));
        // Con VALIDAR, Digifact no emite otra vez un documento que ya certificó.
        adicional.add(mapa("Code", d.referencia(), "Type", "ADENDA",
                "AditionalInfo", List.of(dato("VALIDAR_REFERENCIA_INTERNA", "VALIDAR", null))));

        return mapa("Version", "1.00", "CountryCode", "GT",
                "Header", mapa("DocType", d.tipo(),
                        "IssuedDateTime", FECHA.format(d.emitido().atZone(DteRules.GUATEMALA)
                                .withZoneSameInstant(ZoneOffset.ofHours(-6)).truncatedTo(ChronoUnit.SECONDS)),
                        "Currency", "GTQ"),
                "Seller", mapa("TaxID", e.nit(),
                        "TaxIDAdditionalInfo", List.of(dato("AfiliacionIVA", "GEN", null)),
                        "Name", e.nombre(),
                        "AdditionlInfo", frases,
                        "BranchInfo", mapa("Code", String.valueOf(e.establecimiento()), "Name", e.nombreComercial(),
                                "AddressInfo", direccion(e.direccion()))),
                "Buyer", receptor,
                "ThirdParties", null,
                "Items", renglones,
                "Totals", mapa(
                        "TotalTaxes", mapa("TotalTax", List.of(mapa("Description", "IVA", "Amount", monto(iva)))),
                        "GrandTotal", mapa("InvoiceTotal", monto(d.total()))),
                "AdditionalDocumentInfo", mapa("AdditionalInfo", adicional));
    }

    private static Map<String, Object> renglon(int numero, Dte.Renglon r, BigDecimal base, BigDecimal impuesto) {
        return mapa("Number", String.valueOf(numero), "Codes", null,
                "Type", r.servicio() ? "Servicio" : "Bien",
                "Description", r.descripcion(),
                "Qty", monto(r.cantidad()), "UnitOfMeasure", r.unidad(), "Price", monto(r.precio()),
                "Discounts", r.descuento().signum() == 0 ? null
                        : mapa("Discount", List.of(mapa("Amount", monto(r.descuento())))),
                "Taxes", mapa("Tax", List.of(mapa("Code", "1", "Description", "IVA",
                        "TaxableAmount", monto(base), "Amount", monto(impuesto)))),
                "Totals", mapa("TotalItem", monto(r.total())));
    }

    /** El documento que una nota modifica. */
    private static Map<String, Object> referencia(String tipo, Dte.Origen o) {
        return mapa("Code", tipo, "Type", "COMPLEMENTO", "AditionalInfo", List.of(
                dato("NumeroAutorizacionDocumentoOrigen", o.autorizacion(), null),
                dato("FechaEmisionDocumentoOrigen", o.emitido().toString(), null),
                dato("MotivoAjuste", o.motivo(), null),
                dato("NumeroDocumentoOrigen", o.numero(), null),
                dato("SerieDocumentoOrigen", o.serie(), null)));
    }

    private static Map<String, Object> direccion(Dte.Direccion d) {
        return mapa("Address", d.direccion(), "City", d.codigoPostal(), "District", d.municipio(),
                "State", d.departamento(), "Country", "GT");
    }

    private static Map<String, Object> dato(String nombre, String valor, @Nullable String grupo) {
        return mapa("Name", nombre, "Data", grupo, "Value", valor);
    }

    private static String monto(BigDecimal v) {
        return v.setScale(6, RoundingMode.HALF_UP).toPlainString();
    }

    /** Map.of no admite nulos, y Digifact espera varios campos en null. */
    private static Map<String, Object> mapa(Object... paresClaveValor) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < paresClaveValor.length; i += 2) m.put((String) paresClaveValor[i], paresClaveValor[i + 1]);
        return m;
    }
}
