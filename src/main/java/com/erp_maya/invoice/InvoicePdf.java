package com.erp_maya.invoice;

import com.openhtmltopdf.pdfboxout.PdfBoxRenderer;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import java.io.ByteArrayOutputStream;

/** De la factura en HTML al PDF. */
final class InvoicePdf {

    private static final double MM_POR_PUNTO = 25.4 / 72;

    private InvoicePdf() {}

    static byte[] render(String html) {
        try (ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = builder(html);
            b.toStream(salida);
            b.run();
            return salida.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo generar el PDF de la factura: " + e.getMessage(), e);
        }
    }

    /** Cuánto papel ocupa, dibujada sin guardarla. */
    static int altoMm(String html) {
        try (PdfBoxRenderer r = builder(html).buildPdfRenderer()) {
            r.layout();
            return (int) Math.ceil(r.getRootBox().getHeight() / r.getDotsPerPoint() * MM_POR_PUNTO) + 1;
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo medir la factura: " + e.getMessage(), e);
        }
    }

    private static PdfRendererBuilder builder(String html) {
        PdfRendererBuilder b = new PdfRendererBuilder();
        b.useFastMode();
        b.withHtmlContent(html, null);
        return b;
    }
}
