package com.erp_maya.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La contraseña del certificador se guarda cifrada y solo se lee con la misma clave. */
class CredentialCipherTest {

    private static final String CLAVE = "una-clave-de-prueba-suficientemente-larga-123";

    @Test
    void loCifradoSeLeeConLaMismaClave() {
        CredentialCipher c = new CredentialCipher(CLAVE);
        String guardado = c.cifrar("s3cr3to-Digifact");
        assertTrue(guardado.startsWith("v1:"));
        assertFalse(guardado.contains("s3cr3to"));
        assertEquals("s3cr3to-Digifact", c.descifrar(guardado));
    }

    @Test
    void cadaCifradoUsaUnIvDistinto() {
        CredentialCipher c = new CredentialCipher(CLAVE);
        assertNotEquals(c.cifrar("igual"), c.cifrar("igual"));
    }

    @Test
    void conOtraClaveNoSeLeeYLoDice() {
        String guardado = new CredentialCipher(CLAVE).cifrar("s3cr3to");
        CredentialCipher otra = new CredentialCipher("otra-clave-distinta-pero-igual-de-larga-456");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> otra.descifrar(guardado));
        assertTrue(e.getMessage().contains("CREDENTIALS_KEY"));
    }

    @Test
    void sinClaveArrancaPeroNoGuarda() {
        CredentialCipher c = new CredentialCipher("");
        assertFalse(c.disponible());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.cifrar("x"));
        assertTrue(e.getMessage().contains("CREDENTIALS_KEY"));
    }

    @Test
    void unaClaveCortaNoSeAcepta() {
        CredentialCipher c = new CredentialCipher("corta");
        assertFalse(c.disponible());
        assertThrows(IllegalStateException.class, () -> c.cifrar("x"));
    }
}
