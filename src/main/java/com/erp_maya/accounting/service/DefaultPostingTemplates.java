package com.erp_maya.accounting.service;

import java.util.List;

/**
 * El catálogo mínimo de cuentas y las plantillas con que nace cada empresa.
 *
 * Son las mismas definiciones que siembran las migraciones 095, 097, 118, 119, 125, 140 y 142 para las
 * empresas que ya existían: si cambia una, cambia la otra. Equivalen a lo que antes
 * estaba escrito en Java en cada módulo, así que una empresa nueva contabiliza
 * igual que las de siempre hasta que alguien cambie sus plantillas.
 */
public final class DefaultPostingTemplates {

    private DefaultPostingTemplates() {}

    /** Cuenta del catálogo mínimo y la clave posting.* que la apunta. */
    public record DefaultAccount(String code, String name, String normalBalance, String postingKey) {}

    /** Línea por defecto: la cuenta va por código del catálogo mínimo. */
    public record DefaultLine(String side, String accountCode, boolean usesDocumentAccount,
                              List<String> amounts, String description, boolean useCostCenter) {}

    public record DefaultTemplate(PostingCase useCase, String name, String description, List<DefaultLine> lines) {}

    /** Cuenta de agrupación (no admite partidas) de los niveles 1 a 3 del catálogo mínimo. */
    public record DefaultGroup(String code, String name, String normalBalance, int level) {}

    /**
     * Los niveles de arriba de las cuentas del catálogo mínimo, para que el
     * árbol esté completo (AccountTreeRules): 1 Activo → 11 Activo corriente →
     * 1101 Efectivo → 110101 Caja. Mismas definiciones que las
     * migraciones 098, 119 (el capital), 140 (lo que cobra y paga el banco), 142
     * (la planilla y la depreciación) y 143 (las diferencias de caja).
     */
    public static final List<DefaultGroup> GROUPS = List.of(
            new DefaultGroup("1", "Activo", "debit", 1),
            new DefaultGroup("11", "Activo corriente", "debit", 2),
            new DefaultGroup("1101", "Efectivo y equivalentes", "debit", 3),
            new DefaultGroup("1102", "Cuentas por cobrar", "debit", 3),
            new DefaultGroup("1103", "Inventarios", "debit", 3),
            new DefaultGroup("1104", "Impuestos por cobrar", "debit", 3),
            new DefaultGroup("12", "Activo no corriente", "debit", 2),
            // Lo que un activo ya perdió de valor: resta del activo, por eso es de crédito.
            new DefaultGroup("1202", "Depreciación acumulada", "credit", 3),
            new DefaultGroup("2", "Pasivo", "credit", 1),
            new DefaultGroup("21", "Pasivo corriente", "credit", 2),
            new DefaultGroup("2101", "Cuentas por pagar", "credit", 3),
            new DefaultGroup("2102", "Impuestos por pagar", "credit", 3),
            new DefaultGroup("2103", "Anticipos recibidos", "credit", 3),
            new DefaultGroup("2104", "Obligaciones laborales", "credit", 3),
            new DefaultGroup("3", "Patrimonio", "credit", 1),
            new DefaultGroup("31", "Capital y resultados", "credit", 2),
            new DefaultGroup("3102", "Resultados", "credit", 3),
            new DefaultGroup("4", "Ingresos", "credit", 1),
            new DefaultGroup("41", "Ingresos de operación", "credit", 2),
            new DefaultGroup("4101", "Ventas", "credit", 3),
            new DefaultGroup("42", "Otros ingresos", "credit", 2),
            new DefaultGroup("4201", "Productos financieros", "credit", 3),
            new DefaultGroup("5", "Costos", "debit", 1),
            new DefaultGroup("51", "Costo de ventas", "debit", 2),
            new DefaultGroup("5101", "Costo de ventas", "debit", 3),
            new DefaultGroup("52", "Gastos de operación", "debit", 2),
            new DefaultGroup("5201", "Gastos de administración", "debit", 3),
            new DefaultGroup("6", "Gastos financieros", "debit", 1),
            new DefaultGroup("61", "Gastos bancarios", "debit", 2),
            new DefaultGroup("6101", "Comisiones", "debit", 3));

    /** El ajuste con la cuenta de capital a la que el cierre del ejercicio lleva el resultado. */
    public static final String RESULT_ACCOUNT_KEY = "posting.retained_earnings";

    /** Nivel de las cuentas de detalle del catálogo mínimo. */
    public static final int DETAIL_LEVEL = 4;

    /**
     * El código de la cuenta padre según la nomenclatura del catálogo mínimo:
     * 6 dígitos → 4, 4 → 2, 2 → 1. Null para una de nivel 1.
     */
    public static String parentCode(String code) {
        return switch (code.length()) {
            case 6 -> code.substring(0, 4);
            case 4 -> code.substring(0, 2);
            case 2 -> code.substring(0, 1);
            default -> null;
        };
    }

    public static final List<DefaultAccount> ACCOUNTS = List.of(
            new DefaultAccount("110101", "Caja", "debit", "posting.cash"),
            new DefaultAccount("110102", "Bancos", "debit", "posting.bank"),
            new DefaultAccount("110201", "Clientes", "debit", "posting.receivable"),
            new DefaultAccount("110301", "Inventario de mercaderia", "debit", "posting.inventory"),
            new DefaultAccount("110401", "IVA credito fiscal", "debit", "posting.tax_credit"),
            new DefaultAccount("410101", "Ingresos por ventas", "credit", "posting.revenue"),
            new DefaultAccount("210101", "Proveedores", "credit", "posting.payable"),
            new DefaultAccount("210102", "Mercadería recibida por facturar", "credit", "posting.goods_received"),
            new DefaultAccount("210201", "IVA debito fiscal", "credit", "posting.tax_payable"),
            new DefaultAccount("210301", "Anticipos de clientes", "credit", "posting.customer_advance"),
            new DefaultAccount("510101", "Costo de ventas", "debit", "posting.cost_of_sales"),
            new DefaultAccount("510102", "Mermas y faltantes de inventario", "debit", "posting.shrinkage"),
            new DefaultAccount("310201", "Utilidades acumuladas", "credit", RESULT_ACCOUNT_KEY),
            new DefaultAccount("420101", "Intereses ganados", "credit", "posting.bank_interest"),
            new DefaultAccount("610101", "Comisiones bancarias", "debit", "posting.bank_fees"),
            new DefaultAccount("520101", "Sueldos y salarios", "debit", "posting.payroll_expense"),
            new DefaultAccount("520105", "Cuotas patronales IGSS", "debit", "posting.payroll_social_security"),
            new DefaultAccount("210401", "Sueldos por pagar", "credit", "posting.payroll_payable"),
            new DefaultAccount("210402", "IGSS por pagar", "credit", "posting.social_security_payable"),
            new DefaultAccount("210203", "ISR retenido a empleados", "credit", "posting.payroll_tax_withheld"),
            new DefaultAccount("520104", "Depreciaciones", "debit", "posting.depreciation_expense"),
            new DefaultAccount("520108", "Faltantes y sobrantes de caja", "debit", "posting.cash_difference"),
            new DefaultAccount("120201", "Depreciación acumulada de activos", "credit", "posting.accumulated_depreciation"));

    private static final String D = TemplateEvaluator.DEBIT;
    private static final String C = TemplateEvaluator.CREDIT;

    public static final List<DefaultTemplate> TEMPLATES = List.of(
            new DefaultTemplate(PostingCase.POS_VENTA_CONTADO, "Venta de contado",
                    "El dinero entra a caja; el ingreso va sin IVA y el IVA a su cuenta por pagar.",
                    List.of(new DefaultLine(D, "110101", false, List.of("total"), "{descripcion}", true),
                            new DefaultLine(C, "410101", false, List.of("base"), "Ingresos {ref}", true),
                            new DefaultLine(C, "210201", false, List.of("iva"), "IVA {ref}", true))),
            new DefaultTemplate(PostingCase.POS_VENTA_CREDITO, "Venta al crédito",
                    "El cliente queda debiendo el total; el ingreso va sin IVA y el IVA a su cuenta por pagar.",
                    List.of(new DefaultLine(D, "110201", false, List.of("total"), "{descripcion}", true),
                            new DefaultLine(C, "410101", false, List.of("base"), "Ingresos {ref}", true),
                            new DefaultLine(C, "210201", false, List.of("iva"), "IVA {ref}", true))),
            // Anulación: el espejo de la venta. La partida de la venta no se toca.
            new DefaultTemplate(PostingCase.POS_ANULACION_CONTADO, "Anulación de venta de contado",
                    "Contrapartida de la venta anulada: sale el dinero de caja y se revierten el ingreso y el IVA.",
                    List.of(new DefaultLine(D, "410101", false, List.of("base"), "Anulación ingresos {ref}", true),
                            new DefaultLine(D, "210201", false, List.of("iva"), "Anulación IVA {ref}", true),
                            new DefaultLine(C, "110101", false, List.of("total"), "{descripcion}", true))),
            new DefaultTemplate(PostingCase.POS_ANULACION_CREDITO, "Anulación de venta al crédito",
                    "Contrapartida de la venta anulada: el cliente deja de deber y se revierten el ingreso y el IVA.",
                    List.of(new DefaultLine(D, "410101", false, List.of("base"), "Anulación ingresos {ref}", true),
                            new DefaultLine(D, "210201", false, List.of("iva"), "Anulación IVA {ref}", true),
                            new DefaultLine(C, "110201", false, List.of("total"), "{descripcion}", true))),
            // Nota de crédito: baja el ingreso y el IVA de la venta que devuelve.
            new DefaultTemplate(PostingCase.POS_NOTA_CREDITO_CONTADO, "Nota de crédito con devolución de dinero",
                    "Sale el dinero que se le devuelve al cliente y bajan el ingreso y el IVA.",
                    List.of(new DefaultLine(D, "410101", false, List.of("base"), "Devolución ingresos {ref}", true),
                            new DefaultLine(D, "210201", false, List.of("iva"), "Devolución IVA {ref}", true),
                            new DefaultLine(C, "110101", false, List.of("total"), "{descripcion}", true))),
            new DefaultTemplate(PostingCase.POS_NOTA_CREDITO_CREDITO, "Nota de crédito a la cuenta del cliente",
                    "Baja lo que debe el cliente, el ingreso y el IVA.",
                    List.of(new DefaultLine(D, "410101", false, List.of("base"), "Devolución ingresos {ref}", true),
                            new DefaultLine(D, "210201", false, List.of("iva"), "Devolución IVA {ref}", true),
                            new DefaultLine(C, "110201", false, List.of("total"), "{descripcion}", true))),
            new DefaultTemplate(PostingCase.POS_COSTO_VENTA, "Costo de lo vendido",
                    "Lo vendido deja de ser inventario y pasa a costo. Al anular o devolver se registra al revés.",
                    List.of(new DefaultLine(D, "510101", false, List.of("costo"), "Costo {ref}", true),
                            new DefaultLine(C, "110301", false, List.of("costo"), "Salida de inventario {ref}", true))),
            new DefaultTemplate(PostingCase.COMPRA_RECEPCION, "Entrada de mercadería por compra",
                    "La mercadería entra al inventario; lo que se debe queda pendiente hasta que llegue la factura.",
                    List.of(new DefaultLine(D, "110301", false, List.of("costo"), "{descripcion}", false),
                            new DefaultLine(C, "210102", false, List.of("costo"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.CXP_FACTURA, "Factura de proveedor",
                    "Se le debe el total al proveedor: salda la mercadería ya recibida, separa el IVA que se recupera "
                            + "y lo demás va al gasto elegido en la factura.",
                    List.of(new DefaultLine(D, "210102", false, List.of("mercaderia"), "{descripcion}", false),
                            new DefaultLine(D, "510101", true, List.of("gasto"), "{descripcion}", true),
                            new DefaultLine(D, "110401", false, List.of("iva"), "IVA {ref}", false),
                            new DefaultLine(C, "210101", false, List.of("total"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.CXP_PAGO, "Pago a proveedor",
                    "Baja lo que se le debe al proveedor y sale el dinero de la caja o el banco del pago.",
                    List.of(new DefaultLine(D, "210101", false, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "110101", true, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.INVENTARIO_AJUSTE, "Ajuste, conteo o baja de inventario",
                    "Lo que falta sale del inventario a mermas; lo que sobra entra al inventario y baja las mermas.",
                    List.of(new DefaultLine(D, "510102", false, List.of("faltante"), "{descripcion}", false),
                            new DefaultLine(C, "110301", false, List.of("faltante"), "{descripcion}", false),
                            new DefaultLine(D, "110301", false, List.of("sobrante"), "{descripcion}", false),
                            new DefaultLine(C, "510102", false, List.of("sobrante"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.INVENTARIO_INICIAL, "Existencia inicial",
                    "La existencia con la que arranca un producto entra al inventario contra el patrimonio.",
                    List.of(new DefaultLine(D, "110301", false, List.of("costo"), "{descripcion}", false),
                            new DefaultLine(C, "310201", false, List.of("costo"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.INVENTARIO_CUADRE, "Cuadre del inventario con la bodega",
                    "Iguala el inventario de la contabilidad con lo que vale la bodega, contra la cuenta elegida en el cuadre.",
                    List.of(new DefaultLine(D, "110301", false, List.of("diferencia"), "{descripcion}", false),
                            new DefaultLine(C, "310201", true, List.of("diferencia"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.POS_COBRO_BANCO, "Tarjeta o transferencia al banco",
                    "Lo cobrado con tarjeta o transferencia pasa de la caja a la cuenta de banco que lo recibe.",
                    List.of(new DefaultLine(D, "110102", true, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "110101", false, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.CAJA_DIFERENCIA, "Diferencia al cerrar la caja",
                    "Lo que falta sale de la caja como gasto; lo que sobra entra a la caja y lo baja.",
                    List.of(new DefaultLine(D, "520108", false, List.of("faltante"), "{descripcion}", false),
                            new DefaultLine(C, "110101", false, List.of("faltante"), "{descripcion}", false),
                            new DefaultLine(D, "110101", false, List.of("sobrante"), "{descripcion}", false),
                            new DefaultLine(C, "520108", false, List.of("sobrante"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.CXC_ANTICIPO, "Anticipo de cliente",
                    "El dinero entra a la caja o al banco y se le debe al cliente hasta que se le factura.",
                    List.of(new DefaultLine(D, "110101", true, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "210301", false, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.CXC_ANTICIPO_APLICADO, "Anticipo aplicado a una factura",
                    "El anticipo deja de deberse al cliente y baja lo que él debe de la factura.",
                    List.of(new DefaultLine(D, "210301", false, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "110201", false, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.CXC_COBRO, "Cobro de cliente",
                    "El dinero entra a la caja o al banco del cobro y baja lo que debe el cliente.",
                    List.of(new DefaultLine(D, "110101", true, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "110201", false, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.BANCO_SALDO_INICIAL, "Saldo inicial de una cuenta bancaria",
                    "Lo que ya había en el banco al agregar la cuenta entra contra el patrimonio.",
                    List.of(new DefaultLine(D, "110102", true, List.of("saldo"), "{descripcion}", false),
                            new DefaultLine(C, "310201", false, List.of("saldo"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.BANCO_COMISION, "Comisión del banco",
                    "Lo que cobra el banco es un gasto y sale de la cuenta.",
                    List.of(new DefaultLine(D, "610101", false, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "110102", true, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.BANCO_INTERES, "Interés ganado en el banco",
                    "Lo que paga el banco entra a la cuenta y es un ingreso.",
                    List.of(new DefaultLine(D, "110102", true, List.of("monto"), "{descripcion}", false),
                            new DefaultLine(C, "420101", false, List.of("monto"), "{descripcion}", false))),
            new DefaultTemplate(PostingCase.PROYECTO_CONSUMO, "Consumo de material en proyecto",
                    "El material deja de ser inventario y pasa a costo, en el centro de costo del proyecto.",
                    List.of(new DefaultLine(D, "510101", false, List.of("costo"), "{descripcion}", true),
                            new DefaultLine(C, "110301", false, List.of("costo"), "{descripcion}", true))),
            new DefaultTemplate(PostingCase.PROYECTO_GASTO, "Gasto del proyecto",
                    "El gasto es costo del proyecto, en su centro, y sale de la caja o el banco con que se pagó.",
                    List.of(new DefaultLine(D, "510101", false, List.of("gasto"), "{descripcion}", true),
                            new DefaultLine(C, "110101", true, List.of("gasto"), "{descripcion}", true))),
            new DefaultTemplate(PostingCase.SALUD_CONSUMO, "Consumo de insumos en la cita",
                    "Los insumos usados en la cita dejan de ser inventario y pasan a costo.",
                    List.of(new DefaultLine(D, "510101", false, List.of("costo"), "{descripcion}", true),
                            new DefaultLine(C, "110301", false, List.of("costo"), "{descripcion}", true))),
            new DefaultTemplate(PostingCase.PLANILLA_CIERRE, "Cierre de planilla",
                    "Los sueldos y la cuota patronal son gasto; lo que se le debe a los empleados, al IGSS y a la SAT queda por pagar.",
                    List.of(new DefaultLine(D, "520101", false, List.of("sueldos", "bonificacion"), "Sueldos {ref}", false),
                            new DefaultLine(D, "520105", false, List.of("igss_patronal"), "Cuota patronal {ref}", false),
                            new DefaultLine(C, "210401", false, List.of("liquido"), "Sueldos por pagar {ref}", false),
                            new DefaultLine(C, "210402", false, List.of("igss_laboral", "igss_patronal"), "IGSS {ref}", false),
                            new DefaultLine(C, "210203", false, List.of("isr"), "ISR retenido {ref}", false))),
            new DefaultTemplate(PostingCase.ACTIVOS_DEPRECIACION, "Depreciación del mes",
                    "Lo que los activos perdieron de valor es gasto y baja lo que valen en libros.",
                    List.of(new DefaultLine(D, "520104", false, List.of("depreciacion"), "{descripcion}", false),
                            new DefaultLine(C, "120201", false, List.of("depreciacion"), "{descripcion}", false))));
}
