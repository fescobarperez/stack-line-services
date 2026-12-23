package com.erp_maya.common;

import com.erp_maya.authorization.domain.AuthorizationRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Toda columna jsonb se declara con el tipo JSON de Hibernate. Sin él, el valor
 * viaja como varchar y Postgres rechaza el INSERT: compila, y solo falla (500)
 * al guardar. Así se rompió el alta de solicitudes de autorización.
 */
class ColumnasJsonTest {

    @Test
    void lasColumnasJsonbUsanElTipoJsonDeHibernate() throws Exception {
        Path raiz = Path.of(AuthorizationRequest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> clases;
        try (Stream<Path> archivos = Files.walk(raiz)) {
            clases = archivos.map(p -> raiz.relativize(p).toString())
                    .filter(n -> n.contains("domain") && n.endsWith(".class") && !n.contains("$"))
                    .map(n -> n.substring(0, n.length() - ".class".length()).replace('/', '.').replace('\\', '.'))
                    .toList();
        }
        int revisadas = 0;
        List<String> mal = new ArrayList<>();
        for (String nombre : clases) {
            Class<?> c = Class.forName(nombre, false, getClass().getClassLoader());
            if (!c.isAnnotationPresent(Entity.class)) continue;
            for (Field f : c.getDeclaredFields()) {
                Column col = f.getAnnotation(Column.class);
                if (col == null || !col.columnDefinition().equalsIgnoreCase("jsonb")) continue;
                revisadas++;
                JdbcTypeCode tipo = f.getAnnotation(JdbcTypeCode.class);
                if (tipo == null || tipo.value() != SqlTypes.JSON) mal.add(c.getSimpleName() + "." + f.getName());
            }
        }
        assertTrue(revisadas > 5, "No se encontraron las columnas jsonb: revisadas " + revisadas);
        assertEquals(List.of(), mal);
    }
}
