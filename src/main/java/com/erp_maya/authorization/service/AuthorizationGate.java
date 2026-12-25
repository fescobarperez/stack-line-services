package com.erp_maya.authorization.service;

import com.erp_maya.authorization.dto.AuthorizationDtos;
import com.erp_maya.authorization.repository.AuthorizationRepositories.Requests;
import com.erp_maya.common.TenantContext;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * La compuerta de una operación que puede necesitar autorización: descuento
 * del POS, venta sobre el límite de crédito, cargo o factura de un proyecto.
 *
 * Quien aprobó vio una operación concreta. Por eso la autorización tiene que
 * ser de ese tipo y de ese cliente o proyecto, cubrir el monto y el porcentaje
 * de ahora, y no haber respaldado ya otra: aquí mismo se gasta.
 */
@Singleton
public class AuthorizationGate {

    private static final String APROBADA = "approved";
    /** Los centavos y milésimas que el navegador y el ERP pueden redondear distinto. */
    private static final BigDecimal HOLGURA = new BigDecimal("0.01");

    /**
     * Lo que se va a registrar.
     *
     * @param campo     en qué dato del detalle viene su dueño (`clienteId`, `projectId`); null si no tiene
     * @param dueno     el id que debe traer ese dato
     * @param documento dónde queda usada: el número de la venta o el código del proyecto
     */
    public record Operacion(String tipo, BigDecimal monto, @Nullable String moneda, BigDecimal porcentaje,
                            @Nullable Long sucursalId, @Nullable String campo, @Nullable Long dueno, String documento) {}

    private final AuthorizationService authorizations;
    private final Requests requests;
    private final ObjectMapper json;
    private final TenantContext tenant;

    public AuthorizationGate(AuthorizationService authorizations, Requests requests, ObjectMapper json, TenantContext tenant) {
        this.authorizations = authorizations;
        this.requests = requests;
        this.json = json;
        this.tenant = tenant;
    }

    /**
     * Deja pasar la operación o explica por qué no. Va dentro de la transacción
     * que la registra: si esa falla, la autorización queda sin usar.
     *
     * @param falta el mensaje cuando no trae autorización, a partir del nivel que la puede dar
     * @return la autorización que se gastó; null si no hizo falta
     */
    @Transactional
    public @Nullable Long exigir(Operacion op, @Nullable Long autorizacionId, UnaryOperator<String> falta) {
        var check = authorizations.evaluate(new AuthorizationDtos.EvaluateRequest(
                op.tipo(), op.sucursalId(), op.monto(), op.moneda(), op.porcentaje()));
        if (!check.required()) return null;
        if (autorizacionId == null) throw new IllegalStateException(falta.apply(check.levelName()));

        String motivo = noCubre(authorizations.get(autorizacionId), op);
        if (motivo != null) throw new IllegalStateException("La autorización " + autorizacionId + " " + motivo + ": pide una nueva.");
        // Se gasta con una condición en la base: dos ventas a la vez no pueden usar la misma.
        if (requests.updateUsada(autorizacionId, tenant.getCompanyId(), Instant.now(), op.documento()) == 0) {
            throw new IllegalStateException("La autorización " + autorizacionId + " ya se usó: pide una nueva.");
        }
        return autorizacionId;
    }

    /** Por qué esa autorización no sirve para esta operación; null si sirve. */
    private @Nullable String noCubre(AuthorizationDtos.Response a, Operacion op) {
        if (!APROBADA.equals(a.status())) return "no está aprobada";
        if (!op.tipo().equals(a.type())
                || (op.campo() != null && !op.dueno().equals(dueno(a.payload(), op.campo())))
                || (a.branchId() != null && op.sucursalId() != null && !a.branchId().equals(op.sucursalId()))) {
            return "es de otra operación";
        }
        if (a.usedAt() != null) return "ya se usó en " + a.usedFor();
        if (!alcanza(a.amount(), op.monto())) {
            return "se aprobó por " + dinero(a.amount(), op.moneda()) + " y esto suma " + dinero(op.monto(), op.moneda());
        }
        if (!alcanza(a.percent(), AuthorizationService.guardable(op.porcentaje()))) {
            return "se aprobó hasta " + pct(a.percent()) + " y ahora llegaría a " + pct(op.porcentaje());
        }
        return null;
    }

    private static boolean alcanza(@Nullable BigDecimal autorizado, BigDecimal pedido) {
        return autorizado != null && autorizado.add(HOLGURA).compareTo(pedido) >= 0;
    }

    /** De quién era lo que se pidió, según el detalle de la solicitud. Null si no lo dice. */
    private @Nullable Long dueno(@Nullable String detalle, String campo) {
        if (detalle == null) return null;
        try {
            return json.readValue(detalle, Map.class).get(campo) instanceof Number n ? n.longValue() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static String dinero(@Nullable BigDecimal v, @Nullable String moneda) {
        return (moneda == null || "GTQ".equals(moneda) ? "Q" : moneda) + " " + (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** «97.5 %», con un decimal; así lo escriben también los mensajes de quien usa la compuerta. */
    public static String pct(@Nullable BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(1, RoundingMode.HALF_UP).toPlainString() + " %";
    }
}
