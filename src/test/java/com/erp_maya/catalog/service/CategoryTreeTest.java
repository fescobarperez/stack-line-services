package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Category;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Una categoría abarca sus subcategorías, sin importar el orden ni la profundidad. */
class CategoryTreeTest {

    private static final List<Category> TODAS = List.of(cat(5, "Alacenas", 4L), cat(4, "Cocinas", 3L),
            cat(3, "Hogar", null), cat(8, "Arcos", 7L), cat(7, "Muros", null));

    @Test
    void porId() {
        assertEquals(Set.of(3L, 4L, 5L), CategoryTree.conSubcategorias(TODAS, List.of(3L)));
        assertEquals(Set.of(8L), CategoryTree.conSubcategorias(TODAS, List.of(8L)));
    }

    @Test
    void porNombreSinDistinguirMayusculas() {
        assertEquals(Set.of("hogar", "cocinas", "alacenas"), CategoryTree.nombresConSubcategorias(TODAS, "HOGAR"));
        assertEquals(Set.of("bebidas"), CategoryTree.nombresConSubcategorias(TODAS, "Bebidas"));
        assertEquals(Set.of(), CategoryTree.nombresConSubcategorias(TODAS, " "));
    }

    private static Category cat(long id, String nombre, Long padre) {
        Category c = new Category();
        c.setId(id);
        c.setName(nombre);
        c.setParentId(padre);
        return c;
    }
}
