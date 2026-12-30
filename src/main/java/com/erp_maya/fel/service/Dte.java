package com.erp_maya.fel.service;

import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Un documento listo para certificar, con lo que pide la SAT y nada del
 * certificador: cada uno lo traduce a su formato.
 *
 * @param referencia lo identifica ante el certificador: enviarlo dos veces no emite dos facturas
 * @param origen     el documento que modifica una nota; nulo en una factura
 */
public record Dte(String tipo, Instant emitido, String referencia, Emisor emisor, Receptor receptor,
                  List<Renglon> renglones, @Nullable Origen origen) {

    /** Una frase de la SAT: su tipo y su escenario. */
    public record Frase(int tipo, int escenario) {}

    public record Direccion(String direccion, String codigoPostal, String municipio, String departamento) {}

    public record Emisor(String nit, String nombre, int establecimiento, String nombreComercial,
                         Direccion direccion, List<Frase> frases) {}

    /** @param id NIT sin guion, DPI o «CF» */
    public record Receptor(String id, boolean dpi, String nombre) {}

    /** Los montos llevan el IVA dentro: {@code total = precio × cantidad − descuento}. */
    public record Renglon(boolean servicio, String descripcion, BigDecimal cantidad, String unidad,
                          BigDecimal precio, BigDecimal descuento, BigDecimal total) {}

    public record Origen(String autorizacion, LocalDate emitido, String serie, String numero, String motivo) {}

    public BigDecimal total() {
        return renglones.stream().map(Renglon::total).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
