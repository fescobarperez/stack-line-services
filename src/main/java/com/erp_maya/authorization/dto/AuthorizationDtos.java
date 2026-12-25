package com.erp_maya.authorization.dto;

import com.erp_maya.authorization.domain.AuthorizationLevel;
import com.erp_maya.authorization.domain.AuthorizationRule;
import com.erp_maya.authorization.domain.AuthorizationType;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class AuthorizationDtos {

    /**
     * Consulta previa: ¿esto requiere autorización? El consumidor NUNCA decide
     * por su cuenta; siempre pregunta. Así añadir un caso es configuración.
     */
    @Serdeable
    public record EvaluateRequest(@NotBlank String type, Long branchId,
                                  BigDecimal amount, String currency, BigDecimal percent) {}

    @Serdeable
    public record EvaluateResponse(boolean required, Long ruleId,
                                   Long levelId, String levelName, Short levelRank,
                                   String resolutionMode, String reason) {}

    /**
     * Alta de solicitud. `approverEmail`/`approverPassword` solo en modo PIN;
     * `approverComment` es el motivo que deja ahí quien autoriza (opcional).
     */
    @Serdeable
    public record CreateRequest(@NotBlank String type, Long branchId,
                                BigDecimal amount, String currency, BigDecimal percent,
                                String payload, String reference,
                                String approverEmail, String approverPassword,
                                String approverComment) {}

    @Serdeable
    public record ResolveRequest(@NotNull String decision, String comment,
                                 String approverEmail, String approverPassword) {}

    @Serdeable
    public record StepResponse(Long id, Long approverId, String approverName,
                               String decision, String comment, Instant createdAt) {}

    @Serdeable
    public record Response(Long id, String type, String typeName, Long ruleId,
                           Long requestedBy, String requestedByName, Long branchId, String branchName,
                           BigDecimal amount, String currency, BigDecimal percent,
                           String payload, String status, String resolutionMode,
                           String reference, Long levelId, String levelName,
                           Instant createdAt, Instant resolvedAt,
                           List<StepResponse> steps,
                           /** Cuándo y en qué documento se gastó; nulos si no se ha usado. */
                           Instant usedAt, String usedFor) {}

    // ── Catálogo (/api/authorization-config) ─────────────────────────────

    /** `rank` ordena: mayor = más autoridad. */
    @Serdeable
    public record LevelResponse(Long id, String code, String name, Short rank) {
        public static LevelResponse of(AuthorizationLevel l) {
            return new LevelResponse(l.getId(), l.getCode(), l.getName(), l.getRank());
        }
    }

    @Serdeable
    public record TypeResponse(Long id, String code, String name, String description,
                               String resolutionMode, Boolean active) {
        public static TypeResponse of(AuthorizationType t) {
            return new TypeResponse(t.getId(), t.getCode(), t.getName(), t.getDescription(),
                    t.getResolutionMode(), t.getActive());
        }
    }

    @Serdeable
    public record RuleResponse(Long id, Long typeId, String unit, BigDecimal minValue, BigDecimal maxValue,
                               String currency, Long levelId, Boolean active) {
        public static RuleResponse of(AuthorizationRule r) {
            return new RuleResponse(r.getId(), r.getTypeId(), r.getUnit(), r.getMinValue(), r.getMaxValue(),
                    r.getCurrency(), r.getLevelId(), r.getActive());
        }
    }
}
