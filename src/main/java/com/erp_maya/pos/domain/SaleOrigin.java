package com.erp_maya.pos.domain;

/** De qué parte del ERP salió una factura (sales.origin). */
public final class SaleOrigin {

    /** La caja del mostrador. */
    public static final String POS = "pos";
    /** Caja clínica: consultas, paquetes y anticipos de pacientes. */
    public static final String SALUD = "salud";
    /** El avance o la cotización de un proyecto. */
    public static final String PROYECTOS = "proyectos";

    private SaleOrigin() {}
}
