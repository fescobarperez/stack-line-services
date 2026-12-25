package com.erp_maya.payable.service;

import java.math.BigDecimal;

/** Cómo se reparte en contabilidad la factura de un proveedor. Lógica pura, para probarla sola. */
final class SupplierInvoiceRules {

    private SupplierInvoiceRules() {}

    /**
     * @param merchandise lo que salda mercadería de la orden de compra (la cuenta puente)
     * @param expense     lo demás: servicios, fletes o la diferencia de precio. Negativo
     *                    si el proveedor cobró menos de lo que decía la orden
     */
    record Split(BigDecimal merchandise, BigDecimal expense) {}

    /**
     * Reparte la base de la factura (sin el IVA que se recupera).
     *
     * Primero cubre lo que la orden tiene por facturar; lo que pase de ahí es
     * gasto. Si la factura trae menos, el resto queda pendiente para otra factura,
     * salvo que la diferencia sea de redondeo o que se indique que ya no vendrá
     * otra: entonces se salda completa.
     */
    static Split split(BigDecimal base, BigDecimal pending, BigDecimal tolerance, boolean closesOrder) {
        if (pending == null || pending.signum() <= 0) return new Split(BigDecimal.ZERO, base);
        BigDecimal falta = pending.subtract(base);
        if (falta.compareTo(tolerance) <= 0 || closesOrder) return new Split(pending, base.subtract(pending));
        return new Split(base, BigDecimal.ZERO);
    }
}
