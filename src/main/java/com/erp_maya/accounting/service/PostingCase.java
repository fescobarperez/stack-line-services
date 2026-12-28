package com.erp_maya.accounting.service;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Los puntos del sistema que generan una partida automática.
 *
 * El catálogo vive en el código a propósito: cada caso sabe qué montos produce
 * (la venta sabe su total, su base y su IVA) y eso no es configurable. Lo que
 * decide la empresa es a qué cuentas van, con una plantilla asociada al caso
 * (Contabilidad → Partidas automáticas). Ver docs/partidas-automaticas/SPEC.md.
 *
 * El ejemplo de cada caso cumple sus invariantes (total = base + IVA) y sirve
 * para validar que una plantilla cuadra antes de guardarla.
 */
public enum PostingCase {

    POS_VENTA_CONTADO("pos.venta.contado", "Venta POS de contado", "Ventas",
            List.of(new Amount("total", "Total"), new Amount("base", "Base sin IVA"), new Amount("iva", "IVA"),
                    // Por medio de pago (pago dividido, 103): suman el total.
                    new Amount("efectivo", "En efectivo"), new Amount("tarjeta", "Con tarjeta"),
                    new Amount("transferencia", "Por transferencia"), new Amount("cheque", "Con cheque")),
            null,
            ejemplo("total", "112.00", "base", "100.00", "iva", "12.00",
                    "efectivo", "40.00", "tarjeta", "30.00", "transferencia", "22.00", "cheque", "20.00")),

    POS_VENTA_CREDITO("pos.venta.credito", "Venta POS al crédito", "Ventas",
            List.of(new Amount("total", "Total"), new Amount("base", "Base sin IVA"), new Amount("iva", "IVA")),
            null,
            ejemplo("total", "112.00", "base", "100.00", "iva", "12.00")),

    /**
     * Contrapartida de una venta anulada. La partida de la venta se conserva
     * (es un hecho) y esta la compensa; por defecto es su espejo, pero se
     * configura como cualquier otra (p. ej. a una cuenta de devoluciones).
     */
    POS_ANULACION_CONTADO("pos.anulacion.contado", "Anulación de venta de contado", "Ventas",
            List.of(new Amount("total", "Total"), new Amount("base", "Base sin IVA"), new Amount("iva", "IVA"),
                    // Por medio de pago (pago dividido, 103): suman el total.
                    new Amount("efectivo", "En efectivo"), new Amount("tarjeta", "Con tarjeta"),
                    new Amount("transferencia", "Por transferencia"), new Amount("cheque", "Con cheque")),
            null,
            ejemplo("total", "112.00", "base", "100.00", "iva", "12.00",
                    "efectivo", "40.00", "tarjeta", "30.00", "transferencia", "22.00", "cheque", "20.00")),

    POS_ANULACION_CREDITO("pos.anulacion.credito", "Anulación de venta al crédito", "Ventas",
            List.of(new Amount("total", "Total"), new Amount("base", "Base sin IVA"), new Amount("iva", "IVA")),
            null,
            ejemplo("total", "112.00", "base", "100.00", "iva", "12.00")),

    /**
     * Nota de crédito (Devoluciones). La venta original sigue vigente y esta la
     * reduce; por defecto baja el mismo ingreso que la venta, pero se configura
     * (p. ej. a «Devoluciones y rebajas sobre ventas»). Al anular la nota se
     * usa la misma plantilla con los montos en negativo.
     */
    POS_NOTA_CREDITO_CONTADO("pos.nota_credito.contado", "Nota de crédito con devolución de dinero", "Ventas",
            List.of(new Amount("total", "Total"), new Amount("base", "Base sin IVA"), new Amount("iva", "IVA"),
                    new Amount("efectivo", "En efectivo"), new Amount("tarjeta", "Con tarjeta"),
                    new Amount("transferencia", "Por transferencia"), new Amount("cheque", "Con cheque")),
            null,
            ejemplo("total", "112.00", "base", "100.00", "iva", "12.00",
                    "efectivo", "40.00", "tarjeta", "30.00", "transferencia", "22.00", "cheque", "20.00")),

    POS_NOTA_CREDITO_CREDITO("pos.nota_credito.credito", "Nota de crédito a la cuenta del cliente", "Ventas",
            List.of(new Amount("total", "Total"), new Amount("base", "Base sin IVA"), new Amount("iva", "IVA")),
            null,
            ejemplo("total", "112.00", "base", "100.00", "iva", "12.00")),

    /**
     * Lo que costó lo vendido, con cada salida de bodega de la venta al costo
     * promedio de ese momento. Va en su propia partida para no obligar a nadie a
     * cambiar sus plantillas de venta. La anulación y la devolución usan esta
     * misma plantilla con el monto en negativo y el costo con que salió.
     */
    POS_COSTO_VENTA("pos.costo_venta", "Costo de lo vendido", "Ventas",
            List.of(new Amount("costo", "Costo de la mercadería")),
            null,
            ejemplo("costo", "100.00")),

    /**
     * La tarjeta y la transferencia no se quedan en la gaveta: si la empresa dice a
     * qué cuenta bancaria entran, salen de Caja hacia ese banco. Va aparte de la
     * venta para que valga con cualquier plantilla de venta. Negativo al devolver.
     */
    POS_COBRO_BANCO("pos.cobro_banco", "Cobro con tarjeta o transferencia", "Ventas",
            List.of(new Amount("monto", "Lo que entra al banco")),
            "Cuenta contable del banco",
            ejemplo("monto", "100.00")),

    /** Lo que faltó o sobró en la gaveta al cerrar el turno. */
    CAJA_DIFERENCIA("caja.diferencia", "Diferencia al cerrar la caja", "Ventas",
            List.of(new Amount("faltante", "Lo que faltó"), new Amount("sobrante", "Lo que sobró")),
            null,
            ejemplo("faltante", "100.00", "sobrante", "40.00")),

    CXC_COBRO("cxc.cobro", "Cobro de cliente", "Cobros y pagos",
            List.of(new Amount("monto", "Monto cobrado")),
            "Caja o banco donde entró el dinero",
            ejemplo("monto", "100.00")),

    /** Lo que paga un cliente que no debe nada: se le debe a él hasta que se le factura. */
    CXC_ANTICIPO("cxc.anticipo", "Anticipo de cliente", "Cobros y pagos",
            List.of(new Amount("monto", "Monto del anticipo")),
            "Caja o banco donde entró el dinero",
            ejemplo("monto", "100.00")),

    /** El anticipo baja lo que el cliente debe de la factura que se le emite. Negativo si se anula. */
    CXC_ANTICIPO_APLICADO("cxc.anticipo_aplicado", "Anticipo aplicado a una factura", "Cobros y pagos",
            List.of(new Amount("monto", "Anticipo que se usa")),
            null,
            ejemplo("monto", "100.00")),

    CXP_PAGO("cxp.pago", "Pago a proveedor", "Cobros y pagos",
            List.of(new Amount("monto", "Monto pagado")),
            "Caja o banco de donde salió el dinero",
            ejemplo("monto", "100.00")),

    /**
     * Lo que ya había en el banco al darlo de alta. Como la existencia inicial, no
     * es un ingreso: entra contra el patrimonio. Negativo si estaba en sobregiro.
     */
    BANCO_SALDO_INICIAL("banco.saldo_inicial", "Saldo inicial de una cuenta bancaria", "Bancos",
            List.of(new Amount("saldo", "Saldo inicial")),
            "Cuenta contable del banco",
            ejemplo("saldo", "100.00")),

    BANCO_COMISION("banco.comision", "Comisión del banco", "Bancos",
            List.of(new Amount("monto", "Lo que cobró el banco")),
            "Cuenta contable del banco",
            ejemplo("monto", "100.00")),

    BANCO_INTERES("banco.interes", "Interés ganado en el banco", "Bancos",
            List.of(new Amount("monto", "Lo que pagó el banco")),
            "Cuenta contable del banco",
            ejemplo("monto", "100.00")),

    /**
     * La recepción y la factura llegan en momentos distintos y a veces por
     * montos distintos: la entrada a bodega queda contra una cuenta puente
     * («Mercadería recibida por facturar») que la factura salda.
     */
    COMPRA_RECEPCION("compra.recepcion", "Entrada de mercadería por compra", "Compras",
            List.of(new Amount("costo", "Costo de lo recibido")),
            null,
            ejemplo("costo", "100.00")),

    /**
     * Total = mercadería + gasto + IVA. «Mercadería» es la parte de la factura
     * que corresponde a una orden de compra con existencias; «gasto», todo lo
     * demás: servicios, fletes y la diferencia contra el precio de la orden.
     */
    CXP_FACTURA("cxp.factura", "Factura de proveedor", "Compras",
            List.of(new Amount("total", "Total"), new Amount("iva", "IVA que se recupera"),
                    new Amount("mercaderia", "Mercadería de una orden de compra"),
                    new Amount("gasto", "Gasto: lo que no entra a bodega")),
            "Cuenta del gasto elegida en la factura",
            ejemplo("total", "112.00", "iva", "12.00", "mercaderia", "70.00", "gasto", "30.00")),

    /**
     * Ajustes manuales, conteos físicos y bajas de lotes. Un conteo puede traer
     * las dos cosas a la vez: productos de menos y productos de más.
     */
    INVENTARIO_AJUSTE("inventario.ajuste", "Ajuste, conteo o baja de inventario", "Inventario",
            List.of(new Amount("faltante", "Lo que salió: faltante, merma o vencido"),
                    new Amount("sobrante", "Lo que entró: sobrante")),
            null,
            ejemplo("faltante", "100.00", "sobrante", "40.00")),

    /**
     * La existencia con la que arranca un producto. No es un sobrante: contra
     * la cuenta de mermas aparecería como una ganancia que no existió.
     */
    INVENTARIO_INICIAL("inventario.inicial", "Existencia inicial", "Inventario",
            List.of(new Amount("costo", "Costo de la existencia")),
            null,
            ejemplo("costo", "100.00")),

    /**
     * Iguala el inventario del libro con lo que vale la bodega. La diferencia es
     * negativa cuando el libro tiene de más: la misma plantilla queda al revés.
     */
    INVENTARIO_CUADRE("inventario.cuadre", "Cuadre del inventario con la bodega", "Inventario",
            List.of(new Amount("diferencia", "Bodega menos contabilidad")),
            "Contrapartida elegida en el cuadre",
            ejemplo("diferencia", "100.00")),

    PROYECTO_CONSUMO("proyecto.consumo", "Consumo de material en proyecto", "Proyectos",
            List.of(new Amount("costo", "Costo del material")),
            null,
            ejemplo("costo", "100.00")),

    /** Un gasto anotado en el proyecto y pagado en ese momento. Los tipos suman el total. */
    PROYECTO_GASTO("proyecto.gasto", "Gasto del proyecto", "Proyectos",
            List.of(new Amount("gasto", "Total del gasto"), new Amount("mano_obra", "Mano de obra"),
                    new Amount("material", "Material"), new Amount("compra", "Compra"), new Amount("otros", "Otros")),
            "Caja o banco de donde salió el dinero",
            ejemplo("gasto", "100.00", "mano_obra", "40.00", "material", "30.00", "compra", "20.00", "otros", "10.00")),

    /**
     * Insumos usados en una cita de Salud, al cerrar su lista: salen del
     * inventario al costo promedio. Al reabrir la lista se reversa.
     */
    SALUD_CONSUMO("salud.consumo", "Consumo de insumos en la cita", "Salud",
            List.of(new Amount("costo", "Costo de los insumos")),
            null,
            ejemplo("costo", "100.00")),

    /**
     * La planilla de un mes, al cerrarla: lo que cuesta es gasto y lo que falta
     * pagar queda por pagar. El pago de los sueldos y el del IGSS y la SAT bajan
     * esas cuentas después, cuando salen del banco.
     */
    PLANILLA_CIERRE("planilla.cierre", "Cierre de planilla", "Planilla",
            List.of(new Amount("sueldos", "Salarios base"), new Amount("bonificacion", "Bonificación incentivo"),
                    new Amount("igss_laboral", "IGSS que se descuenta al empleado"),
                    new Amount("igss_patronal", "IGSS que paga la empresa"),
                    new Amount("isr", "ISR que se retiene"), new Amount("liquido", "Líquido a pagar")),
            null,
            // sueldos + bonificación = líquido + IGSS laboral + ISR
            ejemplo("sueldos", "10000.00", "bonificacion", "250.00", "igss_laboral", "483.00",
                    "igss_patronal", "1067.00", "isr", "225.85", "liquido", "9541.15")),

    /** Lo que perdieron de valor en el mes los activos fijos. Las categorías suman el total. */
    ACTIVOS_DEPRECIACION("activos.depreciacion", "Depreciación del mes", "Activos fijos",
            List.of(new Amount("depreciacion", "Total del mes"),
                    new Amount("edificios", "Edificios e instalaciones"), new Amount("maquinaria", "Maquinaria y equipo"),
                    new Amount("vehiculos", "Vehículos"), new Amount("mobiliario", "Mobiliario y equipo"),
                    new Amount("computo", "Equipo de cómputo"), new Amount("herramientas", "Herramientas y utensilios"),
                    new Amount("otros", "Otros activos")),
            null,
            ejemplo("depreciacion", "280.00", "edificios", "10.00", "maquinaria", "20.00", "vehiculos", "30.00",
                    "mobiliario", "40.00", "computo", "50.00", "herramientas", "60.00", "otros", "70.00"));

    /** Un monto que el caso de uso entrega a la plantilla. */
    public record Amount(String key, String label) {}

    private final String code;
    private final String label;
    private final String group;
    private final List<Amount> amounts;
    private final String documentAccount;
    private final Map<String, BigDecimal> example;

    PostingCase(String code, String label, String group, List<Amount> amounts,
                String documentAccount, Map<String, BigDecimal> example) {
        this.code = code;
        this.label = label;
        this.group = group;
        this.amounts = amounts;
        this.documentAccount = documentAccount;
        this.example = example;
    }

    public String code() { return code; }
    public String label() { return label; }
    public String group() { return group; }
    public List<Amount> amounts() { return amounts; }

    /** Qué cuenta trae el documento, o null si el caso no trae ninguna. */
    public String documentAccount() { return documentAccount; }

    public boolean hasDocumentAccount() { return documentAccount != null; }

    public Map<String, BigDecimal> example() { return example; }

    public boolean hasAmount(String key) {
        return amounts.stream().anyMatch(a -> a.key().equals(key));
    }

    public static Optional<PostingCase> byCode(String code) {
        return Arrays.stream(values()).filter(c -> c.code.equals(code)).findFirst();
    }

    private static Map<String, BigDecimal> ejemplo(String... pares) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < pares.length; i += 2) m.put(pares[i], new BigDecimal(pares[i + 1]));
        return Map.copyOf(m);
    }
}
