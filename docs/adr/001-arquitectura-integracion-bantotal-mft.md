# ADR-001 — Arquitectura de integración Bantotal + MFT/PGP/SFTP con conciliación PL/pgSQL

- **Estado:** Aceptado
- **Fecha:** 2026-12-03
- **Contexto de proyecto:** CoreBridge Integration Hub (middleware bancario, migración de Core Bancario **Bantotal**, BPM **Bizagi**, MFT/SFTP).

## Contexto

La migración a un nuevo Core Bancario (**Bantotal**) exige doble canal de interoperabilidad:

1. **Online / transaccional:** Bizagi (BPM) → CoreBridge (REST) → Bantotal (SOAP/XML), con
   idempotencia, auditoría y mapeo de fallos.
2. **Offline / batch:** cierre diario tipo **GoAnywhere MFT**: extraer transacciones aprobadas,
   generar un archivo plano, cifrarlo, transferirlo por **SFTP**, **cuarentenar** ante fallos y
   **conciliar** contra PostgreSQL en **PL/pgSQL**, con estricta ACID e idempotencia.

Necesitamos decisiones explícitas sobre idempotencia, clasificación de errores, formato y
seguridad del archivo batch, reintentos/cuarentena, conciliación y trazabilidad.

## Decisiones

### 1. Idempotencia por `transactionReference`

- `integration_audit_log.transaction_reference` es **UNIQUE**; `IdempotencyService.assertNotDuplicate`
  rechaza peticiones repetidas con el mismo `transactionReference` (o `correlation_id`) con **409
  Conflict** antes de tocar el Core Banking.
- La fila de auditoría se crea **antes** de llamar a Bantotal (`RECEIVED`, transacción
  `REQUIRES_NEW`) y se actualiza a `APPROVED`/`REJECTED`/`FAILED`; el registro de fallo
  **sobrevive** al rollback (`IntegrationAuditService`, `REQUIRES_NEW`). **Sin fallos silenciosos.**
- En MFT, `mft_batch_transfers.batch_id` es **UNIQUE**; `reconcile_daily_batch` hace **UPSERT**
  (`ON CONFLICT (reconciliation_date) DO UPDATE`) → reintentos del cierre no duplican.

### 2. Separación: fallos técnicos SOAP (502) vs rechazo funcional (422/REJECTED)

- **Fallo técnico SOAP** (`SOAP-Fault`, `SoapFaultClientException`, `WebServiceIOException`,
  timeout, respuesta inesperada, `returnCode` ausente, error de unmarshalling): se mapea a
  `BantotalSoapFaultException` `TECHNICAL_SOAP` → **HTTP 502 Bad Gateway** (`ProblemDetail`
  RFC 7807) y se persiste `FAILED`. **Un `<SOAP-ENV:Fault>` nunca se convierte silenciosamente
  en respuesta vacía ni en rechazo de negocio.**
- **Rechazo funcional del Core**: respuesta SOAP válida con `returnCode != 00` (p. ej. `51`
  fondos insuficientes) → **no** es excepción técnica; se persiste `REJECTED` (202) hacia Bizagi.
  `FUNCTIONAL_REJECTION` queda reservado para 422 cuando aplica.
- En MFT, **fallo de transferencia o validación tras reintentos** no es error de negocio: marca
  `QUARANTINED` y **no concilia**.

### 3. Adaptador SOAP Bantotal (Jakarta, Spring WS)

- JAXB/Jakarta (`jakarta.xml.bind.*`, nunca `javax.xml.bind.*`), `jaxb2-maven-plugin` v3+,
  esquema `xsd/bantotal-core.xsd`, `elementFormDefault=qualified`.
- `WebServiceTemplate` con `Jaxb2Marshaller`, timeouts configurables, `faultMessageResolver`
  Spring WS (`SoapFaultMessageResolver`); `MessageDispatcherServlet` en `/ws/*`.
- `correlationId` propagado de REST a SOAP (`X-Correlation-ID`, MDC).

### 4. Cifrado PGP/AES simétrico (Bouncy Castle) — archivo `.csv.pgp`

- Bouncy Castle `bcpg-jdk18on`. Cifrado **simétrico por passphrase** (PBE), algoritmo **AES-256**,
  paquete de integridad, compresión `ZIP`, dato literal binario, salida **ASCII-armored**.
- Passphrase configurable `MFT_PGP_PASSPHRASE` (def. `dev-mft-secret-passphrase`); **nunca** se
  commitean claves privadas ni secretos (`.env.example`, env). Sin claves PGP de producción en
  código.
- `PgpEncryptionService.encrypt/decrypt`; `decrypt` **verifica integridad** (`PGPEncryptedData.
  verify`). No se silencia integridad inválida.

### 5. Archivo plano de conciliación: CSV con cabecera, detalle y control

- Un archivo por lote y fecha; UTF-8; RFC 4180; `H,batchId,date,recordCount,totalAmount`;
  `D,transactionReference,correlationId,sourceSystem,targetSystem,operationType,amount,createdAt`;
  `C,recordCount,totalAmount`.
- **SHA-256** del contenido (`mft_batch_transfers.sha256_checksum`); `record_count`, `total_amount`
  (`NUMERIC(18,2)`); `totalAmount` suma de `amount` de `APPROVED`.
- Validación post-transferencia: re-descarga remota, re-descifrado, re-verificación **SHA-256** y
  tamaño antes de marcar `TRANSFERRED`.

### 6. SFTP (Apache MINA SSHD) + reintentos + cuarentena

- `SftpTransferClient` sobre `sshd-sftp`; configurable `MFT_SFTP_HOST/PORT/USERNAME/PASSWORD`,
  `/upload/outbound`, `/upload/quarantine`.
- **Reintentos con backoff** ante fallos transitorios de conexión; tras agotar reintentos o fallar
  validación, **mueve** el artefacto local y/o remoto a `/upload/quarantine`, marca `QUARANTINED`
  con `error_details`, **no concilia** y **no descarta silenciosamente**.
- `mft_batch_transfers` persiste `status`, `retry_count`, `remote_path`, `error_details`,
  `correlation_id`, checksum; `reconcile` sólo sobre `TRANSFERRED`.

### 7. Conciliación en PL/pgSQL (ACID)

- `reconcile_daily_batch(p_target_date DATE)`: agrega `APPROVED` de `integration_audit_log`
  vs `TRANSFERRED` de `mft_batch_transfers` (por `created_at::date`), calcula `discrepancy_amount`,
  `MATCHED`/`DISCREPANCY`, **UPSERT** en `daily_reconciliation_summary`. `MftOrchestrationService`
  la invoca **solo** tras `TRANSFERRED`.
- `mft_batch_transfers.created_at` se fija a la **fecha del lote** para que `created_at::date =
  p_target_date`. Sesión `SET TIME ZONE 'UTC'`, `hibernate.jdbc.time_zone=UTC`, `TIMESTAMPTZ`.
- Migración Flyway `V3__mft_batch_correlation_id.sql` añade `correlation_id` (regla 2 AGENTS.md).

### 8. Cierre programado

- `MftBatchScheduler` `@Scheduled` (cron UTC, por defecto 02:00, día anterior); **deshabilitado
  por defecto** `MFT_SCHEDULER_ENABLED=false`; `correlation_id` propio por ejecución; sin fallos
  silenciosos (loggea; estado persistido).

### 9. Seguridad y observabilidad

- `X-API-Key` (`/api/v1/**`, incl. `/api/v1/mft/**`); `/ws/**`, actuator health y OpenAPI públicos.
- `X-Correlation-ID` end-to-end (`CorrelationIdFilter`, MDC `correlationId`, `correlation_id` en
  `integration_audit_log` y `mft_batch_transfers`).
- Springdoc OpenAPI/Swagger; RFC 7807 `ProblemDetail`.
- Secretos externalizados; `.env` no se commitea.

## Consecuencias

- **Positivas:** sin fallos silenciosos; reintentable/idempotente; conciliación verificable y
  re-ejecutable; cifrado en reposo/transporte; trazabilidad completa; tests autocontenidos
  (Testcontainers + MINA embebido); `-Werror` limpio.
- **Negativas / trade-offs:** cifrado simétrico (no par de claves PGP de producción aún); layout
  CSV propio (no layout normativo Bantotal/GoAnywhere); conciliación `MATCHED` exige que `record_count`
  y `total_amount` del lote casen con `APPROVED`.
- **Futuro:** claves PGP asimétricas (`private-key-path`/`public-key-path`), layout posicional
  Bantotal, Spring Batch formal, MFT inbound `/upload/inbound`, WSDL Bantotal real, JWT.

## Cumplimiento

`./mvnw clean verify` (compilación `-Werror -Xlint:all`, JAXB, Spotless AOSP, tests) y
`docker compose config`. Idioma: código/identificadores/comentarios `//`/`@param`/`@return`
inglés; Javadoc/docs/ADR español; commits Conventional Commits español.
