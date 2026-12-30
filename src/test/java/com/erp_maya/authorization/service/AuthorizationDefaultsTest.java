package com.erp_maya.authorization.service;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthorizationDefaultsTest {

    @Test
    void cadaBandaApuntaAUnNivelSembrado() {
        Set<String> niveles = AuthorizationDefaults.NIVELES.stream()
                .map(AuthorizationDefaults.Nivel::code).collect(Collectors.toSet());
        AuthorizationDefaults.TIPOS.forEach(t -> t.bandas().forEach(b ->
                assertTrue(niveles.contains(b.level()), t.code() + " usa el nivel " + b.level())));
    }

    @Test
    void lasEmpresasNuevasNacenConLosTiposQueUsanElPosLosProyectosYTino() {
        Set<String> codigos = AuthorizationDefaults.TIPOS.stream()
                .map(AuthorizationDefaults.Tipo::code).collect(Collectors.toSet());
        assertEquals(Set.of("pos_discount", "project_overrun", "project_overbill", "credit_limit", "pos_no_stock", "tino_operation"), codigos);
    }

    @Test
    void tinoSoloPorBandejaYSobreElCienPorCientoDeSuTope() {
        AuthorizationDefaults.Tipo tino = AuthorizationDefaults.TIPOS.stream()
                .filter(t -> t.code().equals("tino_operation")).findFirst().orElseThrow();
        assertEquals("tray", tino.mode(), "TINO no pide credenciales de nadie en el chat");
        assertEquals(1, tino.bandas().size());
        AuthorizationDefaults.Banda b = tino.bandas().get(0);
        assertEquals("percent", b.unit());
        assertEquals("100", b.min());
        assertEquals("supervisor", b.level());
    }
}
