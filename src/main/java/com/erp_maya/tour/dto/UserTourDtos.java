package com.erp_maya.tour.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class UserTourDtos {

    private UserTourDtos() {}

    /** Un recorrido que el usuario ya vio. `status`: completed, skipped o previous. */
    @Serdeable
    public record Seen(String tour, int version, String status) {}

    /** `enabled`: si la empresa deja que salgan solos. `seen`: los que ya vio. */
    @Serdeable
    public record Status(boolean enabled, List<Seen> seen) {}

    /** `lastStep`: en qué paso lo omitió. */
    @Serdeable
    public record Request(@Min(1) int version,
                          @NotNull @Pattern(regexp = "completed|skipped") String status,
                          @Nullable @Size(max = 40) String lastStep) {}
}
