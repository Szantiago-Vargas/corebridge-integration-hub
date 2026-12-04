package com.corebridge.mft;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.security.Security;
import java.util.Date;
import org.bouncycastle.bcpg.ArmoredOutputStream;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openpgp.PGPCompressedData;
import org.bouncycastle.openpgp.PGPCompressedDataGenerator;
import org.bouncycastle.openpgp.PGPEncryptedData;
import org.bouncycastle.openpgp.PGPEncryptedDataGenerator;
import org.bouncycastle.openpgp.PGPEncryptedDataList;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPLiteralData;
import org.bouncycastle.openpgp.PGPLiteralDataGenerator;
import org.bouncycastle.openpgp.PGPObjectFactory;
import org.bouncycastle.openpgp.PGPPBEEncryptedData;
import org.bouncycastle.openpgp.operator.jcajce.JcaKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.jcajce.JcaPGPDigestCalculatorProviderBuilder;
import org.bouncycastle.openpgp.operator.jcajce.JcePBEDataDecryptorFactoryBuilder;
import org.bouncycastle.openpgp.operator.jcajce.JcePBEKeyEncryptionMethodGenerator;
import org.bouncycastle.openpgp.operator.jcajce.JcePGPDataEncryptorBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Cifrado PGP simétrico con Bouncy Castle ({@code bcpg-jdk18on}).
 *
 * <p>Cifrado sin par de claves: usa una frase secreta (passphrase) configurable {@code
 * MFT_PGP_PASSPHRASE} (por defecto {@code dev-mft-secret-passphrase}) como clave PBE; algoritmo
 * {@code AES-256}, paquete de integridad, compresión {@code ZIP} y datos literales binarios. Salida
 * ASCII-armored ({@code .pgp}). {@link #decrypt} revierte y valida la integridad.
 */
@Service
public class PgpEncryptionService {

    /** Proveedor Bouncy Castle. */
    public static final String PROVIDER = BouncyCastleProvider.PROVIDER_NAME;

    /** Sufijo de archivo PGP. */
    public static final String PGP_SUFFIX = ".pgp";

    /** Algoritmo simétrico. */
    public static final int SYMMETRIC_ALGORITHM = PGPEncryptedData.AES_256;

    private static final int BUFFER_SIZE = 1 << 16;

    private final char[] passphrase;

    public PgpEncryptionService(
            @Value("${MFT_PGP_PASSPHRASE:dev-mft-secret-passphrase}") String passphrase) {
        if (Security.getProvider(PROVIDER) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        this.passphrase = (passphrase == null ? "" : passphrase).toCharArray();
    }

    /**
     * Cifra bytes en un mensaje PGP simétrico ASCII-armored.
     *
     * @param plain contenido en claro.
     * @param fileName nombre a embeber como dato literal.
     * @return bytes PGP armored.
     * @throws MftEncryptionException ante fallo de cifrado.
     */
    public byte[] encrypt(byte[] plain, String fileName) {
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            try (OutputStream armored = new ArmoredOutputStream(raw)) {
                PGPEncryptedDataGenerator encryptedDataGenerator =
                        new PGPEncryptedDataGenerator(
                                new JcePGPDataEncryptorBuilder(SYMMETRIC_ALGORITHM)
                                        .setWithIntegrityPacket(true)
                                        .setSecureRandom(new SecureRandom())
                                        .setProvider(PROVIDER));
                encryptedDataGenerator.addMethod(
                        new JcePBEKeyEncryptionMethodGenerator(passphrase).setProvider(PROVIDER));

                try (OutputStream encryptedOut =
                        encryptedDataGenerator.open(armored, new byte[BUFFER_SIZE])) {
                    PGPCompressedDataGenerator compressedDataGenerator =
                            new PGPCompressedDataGenerator(PGPCompressedData.ZIP);
                    try (OutputStream compressedOut = compressedDataGenerator.open(encryptedOut)) {
                        PGPLiteralDataGenerator literalDataGenerator =
                                new PGPLiteralDataGenerator();
                        try (OutputStream literalOut =
                                literalDataGenerator.open(
                                        compressedOut,
                                        PGPLiteralData.BINARY,
                                        fileName == null ? "data" : fileName,
                                        plain.length,
                                        new Date())) {
                            literalOut.write(plain);
                        }
                    }
                }
            }
            return raw.toByteArray();
        } catch (IOException | PGPException ex) {
            throw new MftEncryptionException("Fallo al cifrar PGP: " + ex.getMessage(), ex);
        }
    }

    /**
     * Descifra un mensaje PGP simétrico y verifica la integridad.
     *
     * @param encrypted bytes PGP (armored o binario).
     * @return contenido en claro.
     * @throws MftEncryptionException ante fallo de descifrado o integridad inválida.
     */
    public byte[] decrypt(byte[] encrypted) {
        try (InputStream in = new ByteArrayInputStream(encrypted)) {
            InputStream stream = in;
            // ASCII-armored detection: ArmoredInputStream is safe for binary too, but only wrap
            // when the payload starts with the PGP armor header.
            if (isArmored(encrypted)) {
                stream = new org.bouncycastle.bcpg.ArmoredInputStream(in);
            }

            PGPObjectFactory objectFactory =
                    new PGPObjectFactory(stream, new JcaKeyFingerprintCalculator());
            Object obj = objectFactory.nextObject();
            if (!(obj instanceof PGPEncryptedDataList)) {
                // Some producers emit a marker packet first.
                obj = objectFactory.nextObject();
            }
            if (!(obj instanceof PGPEncryptedDataList encryptedDataList)) {
                throw new MftEncryptionException("Mensaje PGP sin PGPEncryptedDataList", null);
            }

            PGPPBEEncryptedData pbe = null;
            for (PGPEncryptedData encryptedData : encryptedDataList) {
                if (encryptedData instanceof PGPPBEEncryptedData pbeEncryptedData) {
                    pbe = pbeEncryptedData;
                    break;
                }
            }
            if (pbe == null) {
                throw new MftEncryptionException(
                        "Mensaje PGP sin cifrado por passphrase (PBE)", null);
            }

            try (InputStream clear =
                    pbe.getDataStream(
                            new JcePBEDataDecryptorFactoryBuilder(
                                            new JcaPGPDigestCalculatorProviderBuilder().build())
                                    .setProvider(PROVIDER)
                                    .build(passphrase))) {
                PGPObjectFactory plainFactory =
                        new PGPObjectFactory(clear, new JcaKeyFingerprintCalculator());
                Object message = plainFactory.nextObject();
                if (message instanceof PGPCompressedData compressedData) {
                    plainFactory =
                            new PGPObjectFactory(
                                    compressedData.getDataStream(),
                                    new JcaKeyFingerprintCalculator());
                    message = plainFactory.nextObject();
                }
                if (!(message instanceof PGPLiteralData literalData)) {
                    throw new MftEncryptionException("Mensaje PGP sin datos literales", null);
                }
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                try (InputStream literalIn = literalData.getInputStream()) {
                    literalIn.transferTo(result);
                }
                byte[] plain = result.toByteArray();

                if (pbe.isIntegrityProtected() && !pbe.verify()) {
                    throw new MftEncryptionException(
                            "Integridad PGP inválida (verify falló)", null);
                }
                return plain;
            }
        } catch (IOException | PGPException ex) {
            throw new MftEncryptionException("Fallo al descifrar PGP: " + ex.getMessage(), ex);
        }
    }

    private static boolean isArmored(byte[] data) {
        // PGP armor header begins with "-----BEGIN PGP".
        byte[] marker = "-----BEGIN PGP".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        if (data.length < marker.length) {
            return false;
        }
        // Allow leading whitespace/BOM-free prefix: scan first 64 bytes.
        int limit = Math.min(data.length - marker.length, 64);
        for (int i = 0; i <= limit; i++) {
            boolean match = true;
            for (int j = 0; j < marker.length; j++) {
                if (data[i + j] != marker[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return true;
            }
        }
        return false;
    }
}
