package com.corebridge.mft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Tests unitarios de {@link PgpEncryptionService} (cifrado/descifrado PGP simétrico). */
class PgpEncryptionServiceTest {

    private static final String PASSPHRASE = "test-mft-passphrase";

    @Test
    void encryptThenDecryptRoundTripPreservesIntegrity() {
        PgpEncryptionService pgp = new PgpEncryptionService(PASSPHRASE);
        byte[] plain =
                ("H,BATCH-1,2024-01-15,1,100.00\n"
                                + "D,ref-1,corr-1,BIZAGI,BANTOTAL,EXECUTE_CORE_TRANSACTION,100.00,x\n"
                                + "C,1,100.00\n")
                        .getBytes(StandardCharsets.UTF_8);

        byte[] encrypted = pgp.encrypt(plain, "batch.csv");

        assertThat(encrypted).isNotEmpty();
        assertThat(encrypted).isNotEqualTo(plain);
        // ASCII-armored PGP output.
        assertThat(new String(encrypted, StandardCharsets.US_ASCII)).startsWith("-----BEGIN PGP");

        byte[] decrypted = pgp.decrypt(encrypted);
        assertThat(decrypted).isEqualTo(plain);
        assertThat(BatchFileGeneratorService.sha256Hex(decrypted))
                .isEqualTo(BatchFileGeneratorService.sha256Hex(plain));
    }

    @Test
    void emptyPayloadRoundTrip() {
        PgpEncryptionService pgp = new PgpEncryptionService(PASSPHRASE);
        byte[] encrypted = pgp.encrypt(new byte[0], "empty.csv");
        assertThat(pgp.decrypt(encrypted)).isEmpty();
    }

    @Test
    void wrongPassphraseFailsDecryption() {
        byte[] encrypted =
                new PgpEncryptionService(PASSPHRASE).encrypt("secret".getBytes(), "x.csv");
        PgpEncryptionService wrong = new PgpEncryptionService("nope");
        assertThatThrownBy(() -> wrong.decrypt(encrypted))
                .isInstanceOf(MftEncryptionException.class);
    }

    @Test
    void tamperedCiphertextFailsIntegrityOrDecryption() {
        PgpEncryptionService pgp = new PgpEncryptionService(PASSPHRASE);
        byte[] encrypted = pgp.encrypt("integrity".getBytes(), "x.csv");
        byte[] tampered = encrypted.clone();
        int mid = tampered.length / 2;
        tampered[mid] ^= 0x01;
        assertThatThrownBy(() -> pgp.decrypt(tampered)).isInstanceOf(MftEncryptionException.class);
    }

    @Test
    void defaultPassphraseFromRequirement() {
        // ${MFT_PGP_PASSPHRASE:dev-mft-secret-passphrase}
        PgpEncryptionService pgp = new PgpEncryptionService("dev-mft-secret-passphrase");
        byte[] encrypted = pgp.encrypt("x".getBytes(), "x");
        assertThat(pgp.decrypt(encrypted)).isEqualTo("x".getBytes());
    }
}
