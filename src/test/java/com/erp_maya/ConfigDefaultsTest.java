package com.erp_maya;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Micronaut parte el valor por defecto de {@code ${VAR:valor}} en cada «:». Una
 * dirección va entre comillas invertidas; sin ellas, http://localhost:5173 queda
 * en 5173 y los enlaces salen rotos.
 */
class ConfigDefaultsTest {

    private static final Pattern PARTIDO = Pattern.compile("\\$\\{[\\w.-]+:[^`}]*:[^}]*}");

    @Test
    void losValoresPorDefectoConDosPuntosVanEntreComillasInvertidas() throws IOException {
        List<String> rotos = new ArrayList<>();
        try (var archivos = Files.newDirectoryStream(Path.of("src/main/resources"), "application*.properties")) {
            for (Path archivo : archivos) {
                Files.readAllLines(archivo).stream()
                        .filter(l -> !l.startsWith("#") && PARTIDO.matcher(l).find())
                        .forEach(l -> rotos.add(archivo.getFileName() + ": " + l));
            }
        }
        assertEquals(List.of(), rotos);
    }
}
