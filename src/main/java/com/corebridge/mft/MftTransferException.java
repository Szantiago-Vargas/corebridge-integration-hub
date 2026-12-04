package com.corebridge.mft;

/**
 * Fallo de transferencia SFTP o validación de artefacto tras los reintentos; dispara cuarentena.
 */
public class MftTransferException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MftTransferException(String message, Throwable cause) {
        super(message, cause);
    }
}
