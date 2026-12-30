package com.erp_maya.authorization.service;

import com.erp_maya.authorization.domain.AuthorizationLevel;
import com.erp_maya.authorization.domain.AuthorizationRule;
import com.erp_maya.authorization.domain.AuthorizationType;
import com.erp_maya.authorization.repository.AuthorizationRepositories.Levels;
import com.erp_maya.authorization.repository.AuthorizationRepositories.Rules;
import com.erp_maya.authorization.repository.AuthorizationRepositories.Types;
import jakarta.transaction.Transactional;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Juego por defecto del motor de autorizaciones para una empresa nueva.
 *
 * Las migraciones 035, 036, 043, 048, 113, 120 y 149 lo sembraron para las empresas que
 * existían entonces; las que se dan de alta después nacían sin niveles ni
 * tipos, y el POS respondía «tipo no configurado» al primer descuento. Es el
 * mismo contenido que esas migraciones, y después cada empresa lo ajusta.
 *
 * Idempotente: solo crea lo que falta, por código.
 */
@Singleton
public class AuthorizationDefaults {

    record Nivel(String code, String name, short rank) {}

    record Banda(String unit, String min, String max, String level) {}

    record Tipo(String code, String name, String description, String mode, List<Banda> bandas) {}

    static final List<Nivel> NIVELES = List.of(
            new Nivel("operativo", "Operativo", (short) 0),
            new Nivel("supervisor", "Supervisor", (short) 1),
            new Nivel("gerente", "Gerente", (short) 2),
            new Nivel("direccion", "Dirección", (short) 3));

    static final List<Tipo> TIPOS = List.of(
            new Tipo("pos_discount", "Descuento manual en POS",
                    "Descuento de ingreso libre en el punto de venta. Los descuentos de promociones configuradas no requieren autorización.",
                    "both", List.of(new Banda("percent", "10", "30", "supervisor"),
                                    new Banda("percent", "30", null, "gerente"))),
            new Tipo("project_overrun", "Sobrecosto de proyecto",
                    "Un gasto que llevaría el costo del proyecto por encima de lo contratado con el cliente.",
                    "both", List.of(new Banda("percent", "90", "100", "supervisor"),
                                    new Banda("percent", "100", null, "gerente"))),
            new Tipo("project_overbill", "Facturación sobre contrato",
                    "Emitir un documento que lleva lo facturado por encima del monto contratado del proyecto.",
                    "both", List.of(new Banda("percent", "100", null, "gerente"))),
            new Tipo("credit_limit", "Venta sobre el límite de crédito",
                    "Una venta al crédito que deja al cliente debiendo más que su límite. Los clientes con límite en cero no la piden.",
                    "both", List.of(new Banda("percent", "100", null, "supervisor"))),
            new Tipo("pos_no_stock", "Venta sin existencia",
                    "Vender en el punto de venta más de lo que hay en la sucursal. Solo se pide si Configuración → Punto de venta dice «Pedir autorización».",
                    "both", List.of(new Banda("percent", "0", null, "supervisor"))),
            new Tipo("tino_operation", "Operación de TINO sobre su tope",
                    "Un cobro, pago u otra operación que TINO dejó lista y que supera el tope que tiene concedido. Quien la pidió la registra cuando un superior la aprueba.",
                    "tray", List.of(new Banda("percent", "100", null, "supervisor"))));

    private final Levels levels;
    private final Types types;
    private final Rules rules;

    public AuthorizationDefaults(Levels levels, Types types, Rules rules) {
        this.levels = levels;
        this.types = types;
        this.rules = rules;
    }

    @Transactional
    public void seed(Long companyId) {
        Map<String, Long> nivelPorCodigo = new HashMap<>();
        List<AuthorizationLevel> existentes = levels.findByCompanyIdOrderByRankAsc(companyId);
        if (existentes.isEmpty()) {
            for (Nivel n : NIVELES) {
                AuthorizationLevel l = new AuthorizationLevel();
                l.setCompanyId(companyId);
                l.setCode(n.code());
                l.setName(n.name());
                l.setRank(n.rank());
                existentes = append(existentes, levels.save(l));
            }
        }
        existentes.forEach(l -> nivelPorCodigo.put(l.getCode(), l.getId()));

        for (Tipo t : TIPOS) {
            if (types.findByCompanyIdAndCode(companyId, t.code()).isPresent()) continue;
            AuthorizationType tipo = new AuthorizationType();
            tipo.setCompanyId(companyId);
            tipo.setCode(t.code());
            tipo.setName(t.name());
            tipo.setDescription(t.description());
            tipo.setResolutionMode(t.mode());
            tipo = types.save(tipo);
            for (Banda b : t.bandas()) {
                Long nivel = nivelPorCodigo.get(b.level());
                if (nivel == null) continue;   // la empresa renombró sus niveles: la regla la pone ella
                AuthorizationRule r = new AuthorizationRule();
                r.setCompanyId(companyId);
                r.setTypeId(tipo.getId());
                r.setUnit(b.unit());
                r.setMinValue(new BigDecimal(b.min()));
                r.setMaxValue(b.max() == null ? null : new BigDecimal(b.max()));
                r.setLevelId(nivel);
                rules.save(r);
            }
        }
    }

    private static List<AuthorizationLevel> append(List<AuthorizationLevel> lista, AuthorizationLevel l) {
        java.util.ArrayList<AuthorizationLevel> out = new java.util.ArrayList<>(lista);
        out.add(l);
        return out;
    }
}
