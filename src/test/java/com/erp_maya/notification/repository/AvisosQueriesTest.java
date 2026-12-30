package com.erp_maya.notification.repository;

import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.dashboard.repository.DashboardSaleItemRepository;
import com.erp_maya.dashboard.repository.DashboardSaleRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.receivable.repository.CreditSaleRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import com.erp_maya.returns.repository.CreditNoteRepository;
import io.micronaut.data.annotation.Query;
import jakarta.persistence.Entity;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Las consultas de la campana, del Mayor y de ventas son válidas contra las entidades.
 * Un error de tipeo en una sola dejaría a todos sin notificaciones, y sin base
 * de datos no se vería hasta producción: aquí Hibernate las interpreta sin
 * conectarse.
 */
class AvisosQueriesTest {

    @Test
    void todasSeInterpretan() throws Exception {
        List<String> errores = new ArrayList<>();
        int revisadas = 0;
        try (SessionFactory fabrica = fabrica(); Session s = fabrica.openSession()) {
            for (Class<?> repo : List.of(AvisosRepository.class, NotifPurchaseRepository.class, JournalEntryLineRepository.class,
                    SaleRepository.class, CreditSaleRepository.class, PaymentRepository.class, CreditNoteRepository.class,
                    DashboardSaleRepository.class, DashboardSaleItemRepository.class)) {
                for (Method m : repo.getDeclaredMethods()) {
                    Query q = m.getAnnotation(Query.class);
                    if (q == null || q.nativeQuery()) continue;
                    revisadas++;
                    try {
                        if (q.value().stripLeading().startsWith("UPDATE")) s.createMutationQuery(q.value());
                        else s.createSelectionQuery(q.value(), Object.class);
                    } catch (RuntimeException e) {
                        errores.add(m.getName() + ": " + e.getMessage());
                    }
                }
            }
        }
        assertEquals(List.of(), errores);
        assertTrue(revisadas >= 42, "se revisaron " + revisadas);
    }

    private static SessionFactory fabrica() throws IOException, URISyntaxException {
        Configuration c = new Configuration()
                .setProperty("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .setProperty("hibernate.boot.allow_jdbc_metadata_access", "false")
                .setProperty("hibernate.temp.use_jdbc_metadata_defaults", "false");
        Path raiz = Path.of(Quote.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> clases = Files.walk(raiz.resolve("com/erp_maya"))) {
            for (Path p : clases.filter(x -> x.toString().endsWith(".class") && !x.getFileName().toString().contains("$")).toList()) {
                String nombre = raiz.relativize(p).toString().replace('/', '.').replace('\\', '.').replaceAll("\\.class$", "");
                if (!nombre.contains(".domain.")) continue;
                try {
                    Class<?> clase = Class.forName(nombre, false, Quote.class.getClassLoader());
                    if (clase.isAnnotationPresent(Entity.class)) c.addAnnotatedClass(clase);
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return c.buildSessionFactory();
    }
}
