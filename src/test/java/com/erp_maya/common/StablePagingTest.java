package com.erp_maya.common;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.model.Page;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Las pantallas arman la lista completa pidiendo página por página. Si dos
 * filas empatan (misma fecha, por ejemplo) la base puede ordenarlas distinto en
 * cada página: una sale repetida y otra no sale nunca. Por eso toda consulta
 * paginada termina ordenando por el id, que no empata.
 */
class StablePagingTest {

    private static final Path FUENTES = Path.of("src/main/java");
    private static final Pattern NOMBRE_ESTABLE = Pattern.compile("OrderBy(\\w+(Desc|Asc)And)?Id(Desc|Asc)$");
    private static final Pattern CONSULTA_ESTABLE =
            Pattern.compile("ORDER BY .*\\b\\w+\\.id( (DESC|ASC))?\\s*$", Pattern.CASE_INSENSITIVE);

    @Test
    void todaConsultaPaginadaDesempataPorElId() throws Exception {
        List<String> inestables = new ArrayList<>();
        int revisadas = 0;
        for (Class<?> repositorio : repositorios()) {
            for (Method m : repositorio.getDeclaredMethods()) {
                if (!Page.class.equals(m.getReturnType())) continue;
                revisadas++;
                Query consulta = m.getAnnotation(Query.class);
                boolean estable = consulta != null
                        ? CONSULTA_ESTABLE.matcher(consulta.value()).find()
                        : NOMBRE_ESTABLE.matcher(m.getName()).find();
                if (!estable) inestables.add(repositorio.getSimpleName() + "." + m.getName());
            }
        }
        assertTrue(revisadas > 30, "Se revisaron muy pocas consultas: " + revisadas);
        assertEquals(List.of(), inestables, "Consultas paginadas sin el id al final del orden");
    }

    private static List<Class<?>> repositorios() throws IOException, ClassNotFoundException {
        List<Class<?>> clases = new ArrayList<>();
        try (Stream<Path> archivos = Files.walk(FUENTES)) {
            for (Path p : archivos.filter(a -> a.toString().endsWith("Repository.java")).toList()) {
                String ruta = FUENTES.relativize(p).toString();
                clases.add(Class.forName(ruta.substring(0, ruta.length() - ".java".length()).replace('/', '.')));
            }
        }
        return clases;
    }
}
