package com.erp_maya.fel.service;

/** Los estados de un DTE (fel_documents.status). */
public final class FelStatus {

    public static final String AUTORIZADO = "autorizado";
    /** Anulado ante la SAT. */
    public static final String ANULADO = "anulado";
    /** Por certificar: se envía solo, y se reintenta si el certificador no responde. */
    public static final String PENDIENTE = "pendiente";
    /** No lo aceptaron: hay que corregirlo y reenviarlo. */
    public static final String RECHAZADO = "rechazado";
    /** La venta se anuló antes de certificarse: la SAT nunca lo vio. */
    public static final String DESCARTADO = "descartado";

    private FelStatus() {}
}
