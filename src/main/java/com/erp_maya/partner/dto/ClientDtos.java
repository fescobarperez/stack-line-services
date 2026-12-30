package com.erp_maya.partner.dto;

import io.micronaut.core.annotation.Creator;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public final class ClientDtos {

    private ClientDtos() {}

    /**
     * Al editar, lo que llega nulo en tipo, crédito, plazo, saldo inicial,
     * estado, notas y nacimiento se queda como estaba: la ficha del paciente y
     * TINO editan al cliente sin conocer esos campos, y mandarlos en blanco
     * borraba su crédito o reactivaba a un bloqueado.
     *
     * @param notes     vacío las borra; nulo las conserva
     * @param birthDate AAAA-MM-DD; vacío la borra, nulo la conserva
     * @param priceListId la lista de precios; 0 la quita, nulo la conserva. Cambiarla pide permiso en Listas de precios:
     *                    es un descuento en todo lo que compre
     */
    @Serdeable
    public record Request(@NotBlank String name, String nit, String clientType, String address,
                          String phone, String email, BigDecimal creditLimit, Integer paymentTerms,
                          BigDecimal openingBalance, String status,
                          @Nullable @Size(max = 2000) String notes, @Nullable String birthDate,
                          @Nullable Long priceListId) {

        @Creator
        public Request {}

        /** La firma de antes, sin notas ni nacimiento. */
        public Request(String name, String nit, String clientType, String address, String phone, String email,
                       BigDecimal creditLimit, Integer paymentTerms, BigDecimal openingBalance, String status) {
            this(name, nit, clientType, address, phone, email, creditLimit, paymentTerms, openingBalance, status,
                    null, null, null);
        }

        /** Sin tocar la lista de precios. */
        public Request(String name, String nit, String clientType, String address, String phone, String email,
                       BigDecimal creditLimit, Integer paymentTerms, BigDecimal openingBalance, String status,
                       String notes, String birthDate) {
            this(name, nit, clientType, address, phone, email, creditLimit, paymentTerms, openingBalance, status,
                    notes, birthDate, null);
        }
    }

    /** `balance` es derivado (v_client_balance), no un campo del cliente. */
    @Serdeable
    public record Response(Long id, String name, String nit, String clientType, String address,
                           String phone, String email, BigDecimal creditLimit, Integer paymentTerms,
                           BigDecimal balance, BigDecimal openingBalance, String status,
                           @Nullable String notes, @Nullable LocalDate birthDate, @Nullable Instant createdAt,
                           @Nullable PriceListRef priceList) {}

    /** @param applies falso si está desactivada o si el plan ya no incluye las listas: paga el precio público */
    @Serdeable
    public record PriceListRef(Long id, String name, boolean applies) {}
}
