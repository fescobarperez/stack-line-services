package com.erp_maya.security.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TooManyAttemptsException;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.security.dto.AuthDtos;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.time.Instant;

/**
 * Confirma en la pantalla de ingreso que el código de empresa está bien escrito
 * y en qué ambiente se está entrando.
 *
 * Es público, así que dice lo mínimo: el nombre y el ambiente. No dice si la
 * empresa está suspendida: eso lo explica el login.
 */
@Singleton
public class CompanyLookupService {

    private final CompanyRepository companies;
    private final @Nullable String environment;
    /** Solo cuentan los códigos que no existen: una oficina entera entra desde la misma IP. */
    private final AttemptLimiter failures = new AttemptLimiter(60, Duration.ofMinutes(10));

    public CompanyLookupService(CompanyRepository companies,
                                @Value("${erp.environment-label:}") String environment) {
        this.companies = companies;
        this.environment = environment == null || environment.isBlank() ? null : environment.trim();
    }

    public AuthDtos.CompanyPreview find(String code, @Nullable String ip) {
        String origen = ip == null ? "" : ip;
        Instant now = Instant.now();
        if (failures.blocked(origen, now)) {
            throw new TooManyAttemptsException("Demasiados intentos. Prueba de nuevo en unos minutos.");
        }
        return companies.findByCode(code.trim())
                .map(c -> new AuthDtos.CompanyPreview(c.getName(), environment))
                .orElseThrow(() -> {
                    failures.add(origen, now);
                    return new ResourceNotFoundException("Código de empresa no encontrado.");
                });
    }
}
