package com.corebridge.domain;

/** Estado del ciclo de vida de un batch {@link MftBatchTransfer}. */
public enum MftBatchTransferStatus {
    /** Archivo batch generado. */
    GENERATED,
    /** Archivo batch cifrado (PGP/AES). */
    ENCRYPTED,
    /** Batch transferido a remoto MFT/SFTP. */
    TRANSFERRED,
    /** Batch en cuarentena tras fallo. */
    QUARANTINED,
    /** Transferencia batch fallida. */
    FAILED
}
