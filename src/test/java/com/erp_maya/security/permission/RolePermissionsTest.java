package com.erp_maya.security.permission;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RolePermissionsTest {

    @Test
    void elFormatoActualPasaTalCual() {
        assertEquals(Set.of("pos|ver", "pos|crear"), RolePermissions.expand(List.of("pos|ver", "pos|crear")));
    }

    @Test
    void losGruposViejosSeExpandenComoEnElFront() {
        Set<String> p = RolePermissions.expand(List.of("Inventario|ver", "Facturación|crear"));
        assertTrue(p.containsAll(Set.of("inventory|ver", "rawmaterials|ver", "uom|ver", "transfers|ver")));
        assertTrue(p.containsAll(Set.of("billing|crear", "fel|crear", "returns|crear")));
        assertFalse(p.contains("Inventario|ver"));
    }

    @Test
    void losIdsRenombradosYLosCodigosCortosSeTraducen() {
        assertEquals(Set.of("rawmaterials|crear"), RolePermissions.expand(List.of("catalog|crear")));
        assertEquals(Set.of("pos|ver", "pos|crear"), RolePermissions.expand(List.of("pos")));
        assertEquals(Set.of("reports|ver", "purchases|ver"), RolePermissions.expand(List.of("rpt:com")));
    }

    @Test
    void loQueNoSeReconoceSeDescarta() {
        assertEquals(Set.of(), RolePermissions.expand(List.of("pos|borrar", "xyz")));
    }

    @Test
    void elAsteriscoLoPermiteTodo() {
        Set<String> p = RolePermissions.expand(List.of("*"));
        assertTrue(RolePermissions.allows(p, List.of("payroll|eliminar")));
        assertFalse(RolePermissions.allows(Set.of("pos|ver"), List.of("payroll|eliminar")));
        assertTrue(RolePermissions.allows(Set.of("pos|crear"), List.of("clients|crear", "pos|crear")));
    }
}
