package com.erp_maya.loyalty.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Bonus;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Bonuses;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Program;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Tier;
import com.erp_maya.settings.dto.CompanySettingDtos;
import com.erp_maya.settings.repository.CompanySettingRepository;
import com.erp_maya.settings.service.CompanySettingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Las reglas de puntos de cada empresa (Fidelización → Configuración), en
 * company_settings. Lo que no se ha configurado toma los valores de abajo:
 * los niveles que la pantalla mostraba desde siempre, sin bonos y sin que los
 * puntos venzan.
 */
@Singleton
public class LoyaltyProgramService {

    private static final Logger log = LoggerFactory.getLogger(LoyaltyProgramService.class);
    private static final String CATEGORIA = "loyalty";
    static final String PUNTOS = "loyalty.points_per_q10";
    static final String VALOR = "loyalty.point_value";
    static final String MESES = "loyalty.expiry_months";
    static final String CREDITO = "loyalty.earn_on_credit";
    static final String NIVELES = "loyalty.tiers";
    static final String BONOS = "loyalty.bonuses";

    private static final BigDecimal MAX_MULTIPLICADOR = BigDecimal.TEN;
    private static final int MAX_NIVELES = 10;

    static final Program POR_DEFECTO = new Program(BigDecimal.ONE, new BigDecimal("0.10"), 0, false,
            List.of(new Tier("basico", "Básico", 0, BigDecimal.ONE),
                    new Tier("plata", "Plata", 500, new BigDecimal("1.25")),
                    new Tier("oro", "Oro", 2000, new BigDecimal("1.5")),
                    new Tier("platino", "Platino", 5000, new BigDecimal("2"))),
            new Bonuses(new Bonus(false, new BigDecimal("2")), new Bonus(false, new BigDecimal("3")),
                    new Bonus(false, new BigDecimal("1.5"))));

    private final CompanySettingRepository settings;
    private final CompanySettingService ajustes;
    private final TenantContext tenant;
    private final ObjectMapper json = new ObjectMapper();

    public LoyaltyProgramService(CompanySettingRepository settings, CompanySettingService ajustes, TenantContext tenant) {
        this.settings = settings;
        this.ajustes = ajustes;
        this.tenant = tenant;
    }

    @Transactional
    public Program get() {
        return load(tenant.getCompanyId());
    }

    /** Un valor ilegible no puede impedir una venta: se registra y se usa el de defecto. */
    public Program load(Long companyId) {
        Tier[] niveles = leer(companyId, NIVELES, Tier[].class);
        Bonuses bonos = leer(companyId, BONOS, Bonuses.class);
        Program p = new Program(
                numero(companyId, PUNTOS, POR_DEFECTO.pointsPerQ10()),
                numero(companyId, VALOR, POR_DEFECTO.pointValue()),
                numero(companyId, MESES, BigDecimal.ZERO).intValue(),
                "true".equals(texto(companyId, CREDITO)),
                niveles != null && niveles.length > 0 ? List.of(niveles) : POR_DEFECTO.tiers(),
                bonos != null ? bonos : POR_DEFECTO.bonuses());
        try {
            return validar(p);
        } catch (IllegalStateException e) {
            log.warn("reglas de puntos no válidas en la empresa {} ({}); se usan las de defecto", companyId, e.getMessage());
            return POR_DEFECTO;
        }
    }

    @Transactional
    public Program save(Program pedido) {
        Program p = validar(pedido);
        guardar(PUNTOS, p.pointsPerQ10().toPlainString());
        guardar(VALOR, p.pointValue().toPlainString());
        guardar(MESES, String.valueOf(p.expiryMonths()));
        guardar(CREDITO, String.valueOf(p.earnOnCredit()));
        guardar(NIVELES, escribir(p.tiers()));
        guardar(BONOS, escribir(p.bonuses()));
        return p;
    }

    /** Revisa las reglas y las deja listas para usar: niveles ordenados y con su código. */
    static Program validar(Program p) {
        rango(p.pointsPerQ10(), BigDecimal.ZERO, new BigDecimal("1000"), "Los puntos por cada Q10");
        rango(p.pointValue(), BigDecimal.ZERO, new BigDecimal("1000"), "El valor del punto");
        rango(BigDecimal.valueOf(p.expiryMonths()), BigDecimal.ZERO, new BigDecimal("120"), "Los meses de vencimiento");
        for (Bonus b : List.of(p.bonuses().weekend(), p.bonuses().birthday(), p.bonuses().firstOfMonth())) {
            rango(b.multiplier(), BigDecimal.ONE, MAX_MULTIPLICADOR, "El multiplicador de un bono");
        }
        if (p.tiers() == null || p.tiers().isEmpty() || p.tiers().size() > MAX_NIVELES) {
            throw new IllegalStateException("El programa lleva entre 1 y " + MAX_NIVELES + " niveles.");
        }
        List<Tier> niveles = new ArrayList<>();
        Set<String> codigos = new HashSet<>();
        Integer anterior = null;
        for (Tier t : p.tiers().stream().sorted(Comparator.comparing(Tier::minPoints)).toList()) {
            if (t.name() == null || t.name().isBlank()) throw new IllegalStateException("Cada nivel necesita un nombre.");
            if (anterior == null && t.minPoints() != 0) {
                throw new IllegalStateException("El primer nivel tiene que empezar en 0 puntos.");
            }
            if (t.minPoints().equals(anterior)) {
                throw new IllegalStateException("Hay dos niveles que empiezan en " + anterior + " puntos.");
            }
            rango(t.multiplier(), BigDecimal.ZERO, MAX_MULTIPLICADOR, "El multiplicador de " + t.name());
            String codigo = t.code() == null || t.code().isBlank() ? codigo(t.name()) : t.code().trim();
            String base = codigo;
            for (int n = 2; !codigos.add(codigo); n++) codigo = base + "-" + n;
            niveles.add(new Tier(codigo, t.name().trim(), t.minPoints(), t.multiplier()));
            anterior = t.minPoints();
        }
        return new Program(p.pointsPerQ10(), p.pointValue(), p.expiryMonths(), p.earnOnCredit(), niveles, p.bonuses());
    }

    private static void rango(BigDecimal v, BigDecimal min, BigDecimal max, String que) {
        if (v == null || v.compareTo(min) < 0 || v.compareTo(max) > 0) {
            throw new IllegalStateException(que + " va de " + min.toPlainString() + " a " + max.toPlainString() + ".");
        }
    }

    private static String codigo(String nombre) {
        String c = Normalizer.normalize(nombre.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        c = c.length() > 26 ? c.substring(0, 26) : c;
        return c.isEmpty() ? "nivel" : c;
    }

    private void guardar(String clave, String valor) {
        ajustes.put(clave, new CompanySettingDtos.Request(valor, CATEGORIA));
    }

    private @Nullable String texto(Long companyId, String clave) {
        return settings.findByCompanyIdAndSettingKey(companyId, clave)
                .map(s -> s.getSettingValue()).map(String::trim).filter(v -> !v.isEmpty()).orElse(null);
    }

    private BigDecimal numero(Long companyId, String clave, BigDecimal defecto) {
        String v = texto(companyId, clave);
        if (v == null) return defecto;
        try {
            return new BigDecimal(v);
        } catch (NumberFormatException e) {
            log.warn("ajuste {} ilegible en la empresa {}: {}", clave, companyId, v);
            return defecto;
        }
    }

    private <T> @Nullable T leer(Long companyId, String clave, Class<T> tipo) {
        String v = texto(companyId, clave);
        if (v == null) return null;
        try {
            return json.readValue(v, tipo);
        } catch (JsonProcessingException e) {
            log.warn("ajuste {} ilegible en la empresa {}: {}", clave, companyId, e.getOriginalMessage());
            return null;
        }
    }

    private String escribir(Object valor) {
        try {
            return json.writeValueAsString(valor);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudieron guardar las reglas de puntos.", e);
        }
    }
}
