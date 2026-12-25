package com.erp_maya.common;

/** Se lanza cuando alguien agotó sus intentos y tiene que esperar. */
public class TooManyAttemptsException extends RuntimeException {
    public TooManyAttemptsException(String message) {
        super(message);
    }
}
