package com.corebridge.mft;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Cliente SFTP sobre Apache MINA SSHD ({@code sshd-sftp}).
 *
 * <p>Configurable vía {@code application.yml}: {@code mft.sftp.host} ({@code MFT_SFTP_HOST}, def.
 * {@code localhost}), {@code mft.sftp.port} ({@code MFT_SFTP_PORT}, def. {@code 2222}),
 * usuario/contraseña y rutas remotas {@code /upload/outbound} y {@code /upload/quarantine}.
 *
 * <p>Soporta reintentos con backoff ante fallos transitorios de conexión ({@code max-retries},
 * {@code retry-backoff-ms}). Cada operación abre y cierra sesión. Sin fallos silenciosos: los
 * errores definitivos se relanzan como {@link MftTransferException}.
 */
@Component
public class SftpTransferClient {

    private static final Logger log = LoggerFactory.getLogger(SftpTransferClient.class);

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final String remoteOutbound;
    private final String remoteQuarantine;
    private final Duration connectTimeout;
    private final int maxRetries;
    private final long retryBackoffMs;

    public SftpTransferClient(
            @Value("${mft.sftp.host:localhost}") String host,
            @Value("${mft.sftp.port:2222}") int port,
            @Value("${mft.sftp.username:corebridge}") String username,
            @Value("${mft.sftp.password:corebridge}") String password,
            @Value("${mft.sftp.remote-outbound:/upload/outbound}") String remoteOutbound,
            @Value("${mft.sftp.remote-quarantine:/upload/quarantine}") String remoteQuarantine,
            @Value("${mft.sftp.connect-timeout-ms:10000}") long connectTimeoutMs,
            @Value("${mft.sftp.max-retries:3}") int maxRetries,
            @Value("${mft.sftp.retry-backoff-ms:1000}") long retryBackoffMs) {
        this.host = host;
        this.port = port;
        this.username = username;
        this.password = password;
        this.remoteOutbound = remoteOutbound;
        this.remoteQuarantine = remoteQuarantine;
        this.connectTimeout = Duration.ofMillis(connectTimeoutMs);
        this.maxRetries = Math.max(1, maxRetries);
        this.retryBackoffMs = retryBackoffMs;
    }

    /**
     * @return ruta remota de salida {@code /upload/outbound}.
     */
    public String getRemoteOutbound() {
        return remoteOutbound;
    }

    /**
     * @return ruta remota de cuarentena {@code /upload/quarantine}.
     */
    public String getRemoteQuarantine() {
        return remoteQuarantine;
    }

    /**
     * Sube bytes a {@code remotePath} creando directorios remotos, con reintentos.
     *
     * @param content bytes a transferir.
     * @param remotePath ruta remota destino.
     * @throws MftTransferException tras agotar reintentos.
     */
    public void putWithRetry(byte[] content, String remotePath) {
        executeWithRetry("PUT " + remotePath, () -> put(content, remotePath));
    }

    /**
     * Sube un archivo local a {@code remoteDirectory/fileName}, con reintentos.
     *
     * @param localFile archivo local.
     * @param remoteDirectory directorio remoto destino.
     * @param fileName nombre remoto.
     * @throws MftTransferException tras agotar reintentos.
     */
    public void uploadFileWithRetry(Path localFile, String remoteDirectory, String fileName) {
        executeWithRetry(
                "PUT " + remoteDirectory + "/" + fileName,
                () -> {
                    byte[] content = Files.readAllBytes(localFile);
                    put(content, normalize(remoteDirectory) + "/" + fileName);
                });
    }

    /**
     * Descarga bytes de {@code remotePath}, con reintentos.
     *
     * @param remotePath ruta remota.
     * @return contenido remoto.
     * @throws MftTransferException tras agotar reintentos.
     */
    public byte[] getWithRetry(String remotePath) {
        RemoteResult result =
                executeWithRetryResult(
                        "GET " + remotePath, () -> new RemoteResult(get(remotePath)));
        return result.content;
    }

    /**
     * @param remotePath ruta remota.
     * @return {@code true} si existe.
     */
    public boolean exists(String remotePath) {
        try {
            return withSftp(
                    sftp -> {
                        try {
                            sftp.stat(remotePath);
                            return true;
                        } catch (IOException ex) {
                            return false;
                        }
                    });
        } catch (IOException ex) {
            return false;
        }
    }

    /**
     * Sube el artefacto a cuarentena remota {@code /upload/quarantine}, best-effort con reintentos.
     *
     * @param content bytes a poner en cuarentena.
     * @param fileName nombre remoto.
     * @throws MftTransferException si no se pudo poner en cuarentena.
     */
    public void quarantineWithRetry(byte[] content, String fileName) {
        executeWithRetry(
                "QUARANTINE " + fileName,
                () -> put(content, normalize(remoteQuarantine) + "/" + fileName));
    }

    /**
     * Renombra/mueve un archivo remoto, con reintentos.
     *
     * @param fromPath ruta remota origen.
     * @param toPath ruta remota destino.
     * @throws MftTransferException tras agotar reintentos.
     */
    public void renameWithRetry(String fromPath, String toPath) {
        executeWithRetry("RENAME " + fromPath + " -> " + toPath, () -> rename(fromPath, toPath));
    }

    /**
     * Elimina un archivo remoto (best-effort, sin lanzar).
     *
     * @param remotePath ruta remota.
     */
    public void removeQuietly(String remotePath) {
        try {
            withSftp(
                    sftp -> {
                        try {
                            sftp.remove(remotePath);
                        } catch (IOException ignored) {
                            // best-effort
                        }
                        return null;
                    });
        } catch (IOException | RuntimeException ignored) {
            // best-effort
        }
    }

    /**
     * @return nombre del archivo local en la ruta dada.
     */
    public static String fileNameOf(Path path) {
        return path.getFileName().toString();
    }

    // ---- low-level operations ----

    private void put(byte[] content, String remotePath) throws IOException {
        withSftp(
                sftp -> {
                    mkdirs(sftp, parentOf(remotePath));
                    try (OutputStream out =
                            sftp.write(
                                    remotePath,
                                    SftpClient.OpenMode.Write,
                                    SftpClient.OpenMode.Create,
                                    SftpClient.OpenMode.Truncate)) {
                        out.write(content);
                    }
                    return null;
                });
    }

    private byte[] get(String remotePath) throws IOException {
        return withSftp(
                sftp -> {
                    try (InputStream in = sftp.read(remotePath)) {
                        return in.readAllBytes();
                    }
                });
    }

    private void rename(String fromPath, String toPath) throws IOException {
        withSftp(
                sftp -> {
                    mkdirs(sftp, parentOf(toPath));
                    sftp.rename(fromPath, toPath);
                    return null;
                });
    }

    private interface SftpAction<T> {
        T run(SftpClient sftp) throws IOException;
    }

    private <T> T withSftp(SftpAction<T> action) throws IOException {
        SshClient client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(AcceptAllServerKeyVerifier.INSTANCE);
        client.start();
        try (ClientSession session =
                client.connect(username, host, port, null, null)
                        .verify(connectTimeout)
                        .getSession()) {
            session.addPasswordIdentity(password);
            session.auth().verify(connectTimeout);
            try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                return action.run(sftp);
            }
        } finally {
            client.stop();
        }
    }

    private void executeWithRetry(String description, RetryAction action) {
        executeWithRetryResult(
                description,
                () -> {
                    action.run();
                    return new RemoteResult(new byte[0]);
                });
    }

    private RemoteResult executeWithRetryResult(String description, RetryResultAction action) {
        IOException lastIo = null;
        RuntimeException lastRuntime = null;
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            try {
                return action.run();
            } catch (IOException ex) {
                lastIo = ex;
                lastRuntime = null;
                log.warn(
                        "SFTP intento {}/{} falló [{}]: {}",
                        attempt,
                        maxRetries,
                        description,
                        ex.getMessage());
            } catch (RuntimeException ex) {
                lastRuntime = ex;
                lastIo = null;
                log.warn(
                        "SFTP intento {}/{} falló [{}]: {}",
                        attempt,
                        maxRetries,
                        description,
                        ex.getMessage());
            }
            if (attempt < maxRetries) {
                sleepBackoff();
            }
        }
        String message =
                "SFTP agotó "
                        + maxRetries
                        + " reintentos ["
                        + description
                        + "]: "
                        + (lastIo != null ? lastIo.getMessage() : String.valueOf(lastRuntime));
        throw new MftTransferException(message, lastIo != null ? lastIo : lastRuntime);
    }

    private void sleepBackoff() {
        if (retryBackoffMs <= 0) {
            return;
        }
        try {
            Thread.sleep(retryBackoffMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new MftTransferException("Reintento SFTP interrumpido", ex);
        }
    }

    private static void mkdirs(SftpClient sftp, String remoteDir) {
        if (remoteDir == null || remoteDir.isEmpty() || remoteDir.equals("/")) {
            return;
        }
        String normalized = normalize(remoteDir);
        StringBuilder current = new StringBuilder();
        for (String part : normalized.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            current.append('/').append(part);
            try {
                sftp.mkdir(current.toString());
            } catch (IOException ignored) {
                // Directory already exists or cannot be created; the subsequent write will surface
                // any real problem.
            }
        }
    }

    private static String parentOf(String remotePath) {
        int idx = remotePath.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return remotePath.substring(0, idx);
    }

    static String normalize(String remoteDir) {
        if (remoteDir == null || remoteDir.isEmpty()) {
            return "/";
        }
        String s = remoteDir;
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private interface RetryAction {
        void run() throws IOException;
    }

    private interface RetryResultAction {
        RemoteResult run() throws IOException;
    }

    private static final class RemoteResult {
        final byte[] content;

        RemoteResult(byte[] content) {
            this.content = content;
        }
    }
}
