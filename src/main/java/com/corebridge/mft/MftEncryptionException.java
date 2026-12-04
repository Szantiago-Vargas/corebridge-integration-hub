package com.corebridge.mft;

/** Fallo de cifrado/descifrado PGP o verificación de integridad en el pipeline MFT. */
public class MftEncryptionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MftEncryptionException(String message, Throwable cause) {
        super(message, cause);
    }
}
