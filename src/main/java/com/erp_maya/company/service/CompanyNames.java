package com.erp_maya.company.service;

import com.erp_maya.company.domain.Company;

import java.util.function.UnaryOperator;

/**
 * Cómo se llama la empresa en sus documentos.
 *
 * Los dos nombres se escriben en Configuración → Empresa. Sin ellos se usa el
 * nombre con que la empresa se registró en la plataforma, que es el que salía
 * antes: un documento nunca queda sin nombre.
 */
public final class CompanyNames {

    public static final String LEGAL_KEY = "company.legal_name";
    public static final String TRADE_KEY = "company.trade_name";

    private CompanyNames() {}

    /**
     * La razón social: lo que va en reportes, facturas y todo lo que lleva NIT.
     *
     * @param ajuste el valor guardado de una clave; null o vacío si no hay
     */
    public static String legal(UnaryOperator<String> ajuste, Company c) {
        return primero(ajuste.apply(LEGAL_KEY), c != null ? c.getName() : null);
    }

    /** Con el que la conoce el cliente: el comercial, o la razón social si no tiene. */
    public static String trade(UnaryOperator<String> ajuste, Company c) {
        return primero(ajuste.apply(TRADE_KEY), legal(ajuste, c));
    }

    private static String primero(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        return b == null ? "" : b;
    }
}
