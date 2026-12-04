# Convenciones de Desarrollo — CoreBridge Integration Hub

## Descripción General
Middleware de integración financiera desarrollado en **Java 17+ y Spring Boot 3**, diseñado para la interoperabilidad entre flujos BPM (**Bizagi**), servicios SOAP de Core Bancario (**Bantotal**), transferencia segura de archivos batch (**MFT / SFTP con cifrado PGP**) y conciliación relacional en **PostgreSQL (PL/pgSQL)**.

## Estándares Técnicos
- **Lenguaje y Framework:** Java 17+ (`records`, `java.time.*`), Spring Boot 3.x, Jakarta XML Binding (`jakarta.xml.bind.*`).
- **Calidad y Compilación:** Compilación estricta (`-Werror`, `-Xlint:all`) y formateo automático mediante **Spotless** (Google Java Format AOSP).
- **Idioma:**
  - Código fuente, nombres de paquetes/clases/métodos, comentarios internos y pruebas en **inglés**.
  - Documentación arquitectónica (`README.md`, ADRs), Javadocs y mensajes de commit en **español**.
- **Trazabilidad e Idempotencia:**
  - Propagación obligatoria de `X-Correlation-ID` vía MDC en peticiones REST, llamadas SOAP y procesos batch.
  - Control estricto de idempotencia mediante `transactionReference` y persistencia transaccional independiente (`REQUIRES_NEW`) para auditoría de fallos.
- **Seguridad:** Nunca incluir credenciales reales, archivos `.env` ni llaves privadas PGP en el repositorio.

## Comandos de Verificación
Antes de abrir un Pull Request o realizar un commit, validar:
- `./mvnw spotless:apply && ./mvnw clean verify`
- `docker compose config -q`
