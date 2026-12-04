# CoreBridge Integration Hub

Middleware empresarial de integración bancaria en **Java 17 + Spring Boot 3**. Simula la
interoperabilidad durante una **migración de Core Bancario (Bantotal)**, orquestando flujos entre
un BPM (**Bizagi**), servicios **SOAP** de Core Banking, sistemas satélite y pipelines batch de
**Transferencia Gestionada de Archivos (MFT / SFTP)** con cifrado **PGP/AES** y conciliación
**PL/pgSQL** sobre **PostgreSQL 16**.

- **Online:** `Bizagi REST` → `CoreBridge` → `Bantotal SOAP`, con idempotencia, auditoría y
  clasificación de errores (fallo técnico SOAP **502** vs rechazo funcional).
- **Batch (Fase 4, estilo GoAnywhere MFT):** extraer `APPROVED` → archivo CSV con cabecera/detalle/
  control + `SHA-256` → cifrar **PGP simétrico AES-256** (`.csv.pgp`) → **SFTP** `/upload/outbound`
  con reintentos → validación → **cuarentena** `/upload/quarantine` → conciliación
  **`reconcile_daily_batch` PL/pgSQL** (`MATCHED`/`DISCREPANCY`).

Decisiones de arquitectura: [`docs/adr/001-arquitectura-integracion-bantotal-mft.md`](docs/adr/001-arquitectura-integracion-bantotal-mft.md).

## Arquitectura

```mermaid
flowchart LR
    subgraph BPM["BPM"]
        Bizagi["Bizagi BPM"]
    end

    subgraph CoreBridge["CoreBridge Integration Hub (Spring Boot 3)"]
        direction TB
        REST["REST API /api/v1/**\nX-API-Key + X-Correlation-ID\nRFC7807 + OpenAPI"]
        Orch["TransactionOrchestrationService\nidempotencia + auditoría REQUIRES_NEW"]
        SOAP["BantotalSoapClient\nJAXB/Jakarta + Spring WS\ntimeouts; 502 vs 422"]
        MFT["com.corebridge.mft\nBatchFileGenerator\nPgpEncryptionService (BC AES-256)\nSftpTransferClient (MINA SSHD)\nMftOrchestrationService + Scheduler"]
        Audit["IntegrationAuditService"]
        Idem["IdempotencyService"]
    end

    subgraph Core["Core Bancario"]
        Bantotal["Bantotal SOAP\n/ws/bantotal (+ mock)"]
    end

    subgraph MFTzone["MFT / SFTP"]
        SFTP["SFTP atmoz/sftp\n/upload/outbound\n/upload/quarantine"]
    end

    subgraph DB["PostgreSQL 16"]
        PG[("integration_audit_log\nmft_batch_transfers\ndaily_reconciliation_summary")]
        PLSQL["reconcile_daily_batch()\nPL/pgSQL + UPSERT"]
    end

    Bizagi -- "POST /api/v1/integrations/bantotal/transactions" --> REST
    REST --> Orch
    Orch --> Idem
    Orch --> Audit
    Orch --> SOAP
    SOAP -- "SOAP/XML ExecuteCoreTransaction" --> Bantotal
    Bantotal -- "returnCode 00 / 51 / SOAP-Fault" --> SOAP
    Orch --> PG
    Audit --> PG

    Orch --> MFT
    MFT -- "POST /api/v1/mft/batches/execute" --> REST
    MFT --> PGP[".csv.pgp PGP/AES-256"]
    PGP -- "SFTP PUT + reintentos + validación" --> SFTP
    SFTP -. "fallo tras reintentos" .-> Q["/upload/quarantine\nQUARANTINED"]
    MFT --> PLSQL
    PLSQL --> PG
    PLSQL --> MFT
```

## Tecnologías

Java 17, Spring Boot 3.3.x (Web, Web Services/SOAP, Scheduling, Data JPA, Security, Actuator),
Spring WS, Jakarta XML Binding + `jaxb2-maven-plugin` v3, PostgreSQL 16 + **Flyway** (V1/V2/V3/V4) +
**PL/pgSQL**, **Apache MINA SSHD** (`sshd-sftp`), **Bouncy Castle** `bcpg-jdk18on` (PGP/AES),
Springdoc OpenAPI, Maven (`./mvnw`), Docker + `docker-compose.yml` (app + PostgreSQL 16 +
`atmoz/sftp`), JUnit 5 + AssertJ + Mockito + **Testcontainers** + **MockWebServer** + MINA SSHD
embebido, Spotless (AOSP), compilación `-Werror -Xlint:all`.

## Requisitos

- JDK 17+
- Maven Wrapper (`./mvnw`)
- Docker (para `docker compose`, Testcontainers y PostgreSQL/SFTP)

## Ejecución rápida

```bash
cp .env.example .env          # ajustar secretos; nunca commitear .env
docker compose up --build
```

Servicios: app `http://localhost:8080`, PostgreSQL `5432`, SFTP `2222`. Swagger UI
`http://localhost:8080/swagger-ui.html`, OpenAPI `http://localhost:8080/v3/api-docs`, health
`http://localhost:8080/actuator/health`. En compose, `/ws/*` (SOAP mock) y actuator son públicos;
`/api/v1/**` requiere `X-API-Key` (`COREBRIDGE_API_KEY`, def. `dev-local-api-key`).

## Verificación

```bash
./mvnw clean verify        # compila -Werror, genera JAXB, tests + Spotless
docker compose config      # valida Compose
```

## API REST (autenticación `X-API-Key`; `X-Correlation-ID` opcional)

### Fase 3 — Bizagi → CoreBridge → Bantotal

```bash
curl -sS -X POST http://localhost:8080/api/v1/integrations/bantotal/transactions \
  -H 'X-API-Key: dev-local-api-key' -H 'X-Correlation-ID: corr-123' \
  -H 'Content-Type: application/json' \
  -d '{
        "transactionReference": "txn-0001",
        "customerDocumentType": "CC",
        "customerDocumentNumber": "123456789",
        "accountNumber": "ACC-001",
        "operationCode": "DEBIT",
        "amount": 100.00,
        "currency": "COP",
        "valueDate": "2024-01-15"
      }'

curl -sS http://localhost:8080/api/v1/integrations/transactions/txn-0001 \
  -H 'X-API-Key: dev-local-api-key'
```

`POST` → `202` (`APPROVED`/`REJECTED`); `409` duplicado `transactionReference`; `422` rechazo
funcional; `502` `TECHNICAL_SOAP`; `ProblemDetail` RFC 7807. Mock `operationCode=REJECT_TEST` o
`amount>50000` → `returnCode=51`.

### Fase 4 — MFT batch / PGP / SFTP / conciliación

```bash
# Dispara manualmente el cierre diario (generar -> cifrar -> SFTP -> cuarentena -> reconciliar)
curl -sS -X POST 'http://localhost:8080/api/v1/mft/batches/execute?date=2024-01-15' \
  -H 'X-API-Key: dev-local-api-key'

# Consulta la conciliación del día (MATCHED / DISCREPANCY)
curl -sS http://localhost:8080/api/v1/mft/reconciliation/2024-01-15 \
  -H 'X-API-Key: dev-local-api-key'
```

`POST /api/v1/mft/batches/execute?date=YYYY-MM-DD` → `MftBatchTransfer` (`TRANSFERRED` o
`QUARANTINED`, con `sha256Checksum`, `recordCount`, `totalAmount`, `remotePath`, `errorDetails`,
`correlationId`); `GET /api/v1/mft/reconciliation/{date}` → `DailyReconciliationSummary` o `404`.

### Reportería Operativa (Excel / Power BI)

- **Vista SQL** `v_operational_reconciliation_report` (Flyway **V4**): une `daily_reconciliation_summary`
  con el conteo de lotes `TRANSFERRED` vs `QUARANTINED` por fecha (`mft_batch_transfers.created_at::date`),
  incluyendo `api_approved_count`, `api_total_amount`, `mft_reported_count`, `mft_total_amount`,
  `discrepancy_amount`, `status` (`MATCHED/DISCREPANCY`), `executed_at`, `transferred_count`,
  `quarantined_count`, `transferred_total_amount`, `quarantined_total_amount`. Lista para Power BI / Excel
  (`SELECT * FROM v_operational_reconciliation_report ...`).
- **Export CSV** `GET /api/v1/mft/reconciliation/export?from=YYYY-MM-DD&to=YYYY-MM-DD` (rango inclusivo,
  `X-API-Key`): descarga `reconciliation-report.csv`, **UTF-8 con BOM** (`EF BB BF`, Excel abre los
  acentos), RFC 4180, `Content-Disposition: attachment; filename="reconciliation-report.csv"`,
  `text/csv;charset=UTF-8`. En Excel: *Datos → Desde texto/CSV* eligiendo UTF-8. En Power BI:
  *Obtener datos → CSV* o *SQL Server* contra la vista.

```bash
curl -sS -H 'X-API-Key: dev-local-api-key' \
  'http://localhost:8080/api/v1/mft/reconciliation/export?from=2024-01-01&to=2024-01-31' \
  -o reconciliation-report.csv
```

## SOAP Bantotal

`MessageDispatcherServlet` en `/ws/*`. Mock público `/ws/bantotal` (`@Endpoint`, `returnCode=00`,
`51` si `amount>50000` o `operationCode=REJECT_TEST`). Contrato `xsd/bantotal-core.xsd`
(ns `http://corebridge.com/soap/bantotal`, Jakarta). `BANTOTAL_SOAP_URL`. Timeouts
`BANTOTAL_SOAP_CONNECT_TIMEOUT_MS` / `BANTOTAL_SOAP_READ_TIMEOUT_MS`. Los `<SOAP-ENV:Fault>`
→ `TECHNICAL_SOAP` **502** (nunca respuesta vacía/202); `returnCode` ausente → 502.

## Pipeline MFT (detalle)

1. **Generar** (`BatchFileGeneratorService`): `APPROVED` de la fecha → CSV UTF-8; `H`/`D`/`C`;
   `SHA-256`; `recordCount`; `totalAmount`. Persiste `GENERATED`.
2. **Cifrar** (`PgpEncryptionService`, Bouncy Castle): PGP simétrico **AES-256** PBE,
   `MFT_PGP_PASSPHRASE`, ASCII-armored `.csv.pgp`, integridad; `ENCRYPTED`.
3. **Transferir** (`SftpTransferClient`, MINA SSHD): `/upload/outbound`; **reintentos + backoff**;
   **validación** (re-descarga + re-descifrado + `SHA-256` + tamaño); `TRANSFERRED`.
4. **Cuarentena**: tras reintentos o validación, mueve local/remoto a `/upload/quarantine`;
   `QUARANTINED` + `error_details`; **no concilia**; sin fallos silenciosos.
5. **Conciliar** (`reconcile_daily_batch`, PL/pgSQL, ACID): `MATCHED`/`DISCREPANCY`, UPSERT en
   `daily_reconciliation_summary`; sólo sobre `TRANSFERRED`.
6. **Programado** (`MftBatchScheduler`, `@Scheduled` UTC): `MFT_SCHEDULER_ENABLED` (def. `false`),
   `MFT_SCHEDULER_CRON`, día anterior.

## Configuración (`.env`, ver `.env.example`)

App `SERVER_PORT`, `SPRING_PROFILES_ACTIVE`, `LOG_LEVEL_*`; BD `DB_URL/DB_USERNAME/DB_PASSWORD`,
`POSTGRES_*`, `JPA_DDL_AUTO`, `FLYWAY_ENABLED`, `SET TIME ZONE 'UTC'`; seguridad
`COREBRIDGE_API_KEY`, `SPRING_SECURITY_USER_*`; SOAP `BANTOTAL_SOAP_URL`, `BANTOTAL_SOAP_*`,
`BANTOTAL_SOAP_CONNECT_TIMEOUT_MS`, `BANTOTAL_SOAP_READ_TIMEOUT_MS`; **MFT** `MFT_SFTP_HOST`
(def `localhost`), `MFT_SFTP_PORT` (def `2222`), `MFT_SFTP_USERNAME`, `MFT_SFTP_PASSWORD`,
`MFT_SFTP_REMOTE_OUTBOUND` `/upload/outbound`, `MFT_SFTP_REMOTE_QUARANTINE` `/upload/quarantine`,
`MFT_SFTP_REMOTE_INBOUND`, `MFT_SFTP_CONNECT_TIMEOUT_MS`, `MFT_SFTP_MAX_RETRIES`,
`MFT_SFTP_RETRY_BACKOFF_MS`, `MFT_PGP_PASSPHRASE` (def `dev-mft-secret-passphrase`),
`MFT_LOCAL_WORK_DIR`, `MFT_LOCAL_QUARANTINE_DIR`, `MFT_SCHEDULER_ENABLED`, `MFT_SCHEDULER_CRON`,
SFTP `atmoz/sftp` `SFTP_*`, `PGP_*`.

## Auditoría e idempotencia

`integration_audit_log` (`transaction_reference` UNIQUE, `correlation_id`, status
`RECEIVED/APPROVED/REJECTED/FAILED`, payloads, `amount`, `created_at/updated_at` UTC);
`mft_batch_transfers` (`batch_id` UNIQUE, `correlation_id`, `sha256_checksum`, `record_count`,
`total_amount`, status `GENERATED/ENCRYPTED/TRANSFERRED/QUARANTINED/FAILED`, `remote_path`,
`retry_count`, `error_details`, `created_at`); `daily_reconciliation_summary`
(`reconciliation_date` UNIQUE, `MATCHED/DISCREPANCY`, UPSERT). Todo fallo persistido; `REQUIRES_NEW`.

## Convenciones (AGENTS.md)

Código, identificadores, comentarios `//`, `@param`/`@return`, XSD, SQL, YAML, tests en **inglés**;
**Javadoc**, `README`, `AGENTS.md`, `docs/`, ADRs y **commits Conventional Commits** en **español**.
Sin `TODO` ni tests stub; `-Werror`; Spotless AOSP; `.env` no se commitea. Ver `AGENTS.md`.
