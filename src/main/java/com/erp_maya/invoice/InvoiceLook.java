package com.erp_maya.invoice;

import io.micronaut.core.annotation.Nullable;

/**
 * Con qué se dibuja una factura: el diseño y lo que pone la empresa.
 *
 * @param logo         nulo si no tiene o si el diseño no lo lleva
 * @param companyColor el de su marca, {@code #rrggbb}
 * @param footer       su texto al pie, sin formato; nulo = las gracias de siempre
 */
public record InvoiceLook(InvoiceStyle style, @Nullable Logo logo, @Nullable String companyColor, @Nullable String footer) {

    public static final InvoiceLook STANDARD = new InvoiceLook(InvoiceStyle.STANDARD, null, null, null);

    /** La imagen va dentro de la factura ({@code data:}): ni la impresión ni el PDF salen a buscarla a internet. */
    public record Logo(String dataUri, int width, int height) {

        /** Lo más grande que quepa, sin deformarlo ni ampliarlo. */
        String img(int maxAncho, int maxAlto) {
            double escala = Math.min(1, Math.min((double) maxAncho / width, (double) maxAlto / height));
            return "<img src=\"" + InvoiceText.esc(dataUri) + "\" style=\"width: " + Math.max(1, Math.round(width * escala))
                    + "px; height: " + Math.max(1, Math.round(height * escala)) + "px\" alt=\"\"/>";
        }
    }

    String color() {
        InvoiceOptions o = style.options();
        if (o.companyColor() && InvoiceColor.valido(companyColor)) return companyColor;
        return InvoiceColor.valido(o.color()) ? o.color() : InvoiceColor.TINTA;
    }
}
