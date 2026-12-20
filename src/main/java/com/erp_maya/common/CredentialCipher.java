package com.erp_maya.common;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Cifra en reposo las credenciales de terceros (el certificador FEL) con
 * AES-256-GCM y la clave CREDENTIALS_KEY del servidor.
 *
 * Formato guardado: {@code v1:} + base64(iv de 12 bytes + texto cifrado con
 * su etiqueta). El prefijo de versión deja cambiar el esquema sin adivinar.
 *
 * Sin clave el servicio arranca igual: lo único que falla, con un mensaje que
 * dice qué falta, es guardar o leer una credencial. Cambiar la clave deja
 * ilegibles las guardadas: hay que volver a escribirlas.
 */
@Singleton
public class CredentialCipher {

    private static final String PREFIJO = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MINIMO_CARACTERES = 32;

    private final SecretKeySpec clave;
    private final String motivoSinClave;
    private final SecureRandom azar = new SecureRandom();

    public CredentialCipher(@Value("${erp.credentials.key:}") String claveCruda) {
        String valor = claveCruda == null ? "" : claveCruda.trim();
        if (valor.isEmpty()) {
            this.clave = null;
            this.motivoSinClave = "Falta la variable CREDENTIALS_KEY en el servidor: sin ella no se "
                    + "pueden guardar ni leer las credenciales del certificador.";
        } else if (valor.length() < MINIMO_CARACTERES) {
            this.clave = null;
            this.motivoSinClave = "CREDENTIALS_KEY debe tener al menos " + MINIMO_CARACTERES
                    + " caracteres (generarla con: openssl rand -base64 48).";
        } else {
            this.clave = new SecretKeySpec(sha256(valor), "AES");
            this.motivoSinClave = null;
        }
    }

    /** Si hay clave utilizable. La pantalla lo usa para avisar antes de guardar. */
    public boolean disponible() {
        return clave != null;
    }

    public String cifrar(String texto) {
        exigirClave();
        try {
            byte[] iv = new byte[IV_BYTES];
            azar.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, clave, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cifrado = cipher.doFinal(texto.getBytes(StandardCharsets.UTF_8));
            byte[] todo = ByteBuffer.allocate(iv.length + cifrado.length).put(iv).put(cifrado).array();
            return PREFIJO + Base64.getEncoder().encodeToString(todo);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo cifrar la credencial: " + e.getMessage(), e);
        }
    }

    public String descifrar(String guardado) {
        exigirClave();
        if (guardado == null || !guardado.startsWith(PREFIJO)) {
            throw new IllegalStateException("La credencial guardada tiene un formato desconocido: vuelve a escribirla.");
        }
        try {
            byte[] todo = Base64.getDecoder().decode(guardado.substring(PREFIJO.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, clave, new GCMParameterSpec(TAG_BITS, todo, 0, IV_BYTES));
            byte[] plano = cipher.doFinal(todo, IV_BYTES, todo.length - IV_BYTES);
            return new String(plano, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // GCM falla aquí si la clave cambió o el dato se alteró: no hay
            // forma de recuperarla, solo de volver a escribirla.
            throw new IllegalStateException("No se pudo leer la credencial guardada (¿cambió CREDENTIALS_KEY?). "
                    + "Vuelve a escribir la contraseña del certificador.", e);
        }
    }

    private void exigirClave() {
        if (clave == null) throw new IllegalStateException(motivoSinClave);
    }

    private static byte[] sha256(String valor) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(valor.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("La JVM no tiene SHA-256", e);
        }
    }
}
