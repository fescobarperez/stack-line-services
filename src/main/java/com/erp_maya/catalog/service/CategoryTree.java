package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Category;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Elegir una categoría incluye todo lo que cuelga de ella: «Hogar» abarca «Cocinas» y «Closets». */
public final class CategoryTree {

    private CategoryTree() {}

    /** Las categorías dadas y sus subcategorías, a cualquier nivel. */
    public static Set<Long> conSubcategorias(List<Category> todas, Collection<Long> raices) {
        Set<Long> ids = new HashSet<>(raices);
        boolean crecio = true;
        while (crecio) {
            crecio = false;
            for (Category c : todas) {
                if (c.getParentId() != null && ids.contains(c.getParentId())) crecio |= ids.add(c.getId());
            }
        }
        return ids;
    }

    /** Lo mismo por nombre, en minúsculas: hay datos que guardan el nombre y no el id. */
    public static Set<String> nombresConSubcategorias(List<Category> todas, String nombre) {
        if (nombre == null || nombre.isBlank()) return Set.of();
        String buscado = nombre.trim();
        Set<Long> ids = conSubcategorias(todas, todas.stream()
                .filter(c -> buscado.equalsIgnoreCase(c.getName())).map(Category::getId).toList());
        Set<String> nombres = new HashSet<>(Set.of(buscado.toLowerCase()));
        todas.stream().filter(c -> ids.contains(c.getId())).forEach(c -> nombres.add(c.getName().toLowerCase()));
        return nombres;
    }
}
