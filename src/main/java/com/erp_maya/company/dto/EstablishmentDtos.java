package com.erp_maya.company.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** DTOs del establecimiento SAT. */
public final class EstablishmentDtos {

    private EstablishmentDtos() {}

    @Serdeable
    public record Request(@NotNull Integer satCode, String commercialName, String address,
                          String phone, String status,
                          @Nullable @Size(max = 10) String postalCode, @Nullable @Size(max = 50) String municipality,
                          @Nullable @Size(max = 50) String department) {}

    @Serdeable
    public record Response(Long id, Integer satCode, String commercialName, String address,
                           String phone, String status,
                           @Nullable String postalCode, @Nullable String municipality, @Nullable String department) {}
}
