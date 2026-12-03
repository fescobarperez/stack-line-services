package com.erp_maya.agent.attachment;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Subida de un archivo al chat del asistente: una imagen (el navegador ya la mandó reducida) o un PDF. */
public final class AgentAttachmentDtos {

    private AgentAttachmentDtos() {
    }

    /** contentBase64 sin el prefijo data:. */
    @Serdeable
    public record Upload(@NotBlank String contentBase64, @NotBlank String mimeType,
                         @Nullable @Size(max = 160) String fileName) {
    }

    @Serdeable
    public record Saved(Long id, String mimeType, int sizeBytes) {
    }
}
