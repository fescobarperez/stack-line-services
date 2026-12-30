package com.erp_maya.invoice;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

/**
 * Lo que un diseño cambia sin programar. Se guarda en JSON: una opción nueva entra apagada en los
 * diseños que ya existen, y apagada tiene que significar «como hasta hoy».
 *
 * @param color          {@code #rrggbb}; en el rollo no se usa, la impresora es de un solo color
 * @param companyColor   usa el de la marca de la empresa, y {@code color} solo si no tiene
 * @param discountColumn sin ella el descuento va bajo el producto; el rollo no tiene columnas
 * @param signature      la línea de firma va siempre; una venta al crédito la lleva aunque esté apagado
 * @param hideVoidReason una anulada no dice por qué; que está anulada lo dice siempre
 * @param voidFrame      «ANULADA» con marco; nulo = como el papel: en una hoja sí, en un rollo no
 * @param voidMark       dónde va «ANULADA»; nulo = en su lugar, bajo el encabezado
 */
@Serdeable
public record InvoiceOptions(@Nullable String color, boolean companyColor, boolean logo, boolean productCode,
                             boolean discountColumn, boolean payment, boolean cashier, boolean signature,
                             boolean hideVoidReason, @Nullable Boolean voidFrame, @Nullable InvoiceMark voidMark) {}
