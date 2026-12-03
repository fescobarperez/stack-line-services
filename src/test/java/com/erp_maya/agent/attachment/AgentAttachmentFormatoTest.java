package com.erp_maya.agent.attachment;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** El tipo de un adjunto sale de sus bytes, no de lo que declare el navegador. */
class AgentAttachmentFormatoTest {

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void reconoceImagenesYPdf() {
        assertEquals("image/jpeg", AgentAttachmentService.formato(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0}));
        assertEquals("image/png", AgentAttachmentService.formato(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}));
        assertEquals("image/webp", AgentAttachmentService.formato(ascii("RIFF\0\0\0\0WEBPVP8 ")));
        assertEquals("application/pdf", AgentAttachmentService.formato(ascii("%PDF-1.7\n%âãÏÓ\n")));
        assertEquals("application/pdf", AgentAttachmentService.formato(ascii("%PDF-")));
    }

    @Test
    void unPdfConBasuraAlInicioTambienEsPdf() {
        assertEquals("application/pdf", AgentAttachmentService.formato(ascii("\r\n﻿basura %PDF-1.4\n")));
        // Más allá del primer KB ya no cuenta como cabecera.
        assertNull(AgentAttachmentService.formato(ascii("x".repeat(1100) + "%PDF-1.4")));
    }

    @Test
    void loDemasSeRechaza() {
        assertNull(AgentAttachmentService.formato(ascii("PK\u0003\u0004 docx")));
        assertNull(AgentAttachmentService.formato(ascii("%PD")));
        assertNull(AgentAttachmentService.formato(ascii("<html><script>")));
        assertNull(AgentAttachmentService.formato(new byte[0]));
    }
}
