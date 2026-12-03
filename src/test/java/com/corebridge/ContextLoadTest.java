package com.corebridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Smoke test: el contexto Spring completo carga contra Testcontainers PostgreSQL autocontenido,
 * Flyway aplica V1 y V2 limpio al iniciar, y el procedimiento de reconciliación existe.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ContextLoadTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired private Flyway flyway;

    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void contextLoads() {
        // Spring context started successfully against Testcontainers PostgreSQL.
    }

    @Test
    void flywayMigrationsV1AndV2Applied() {
        Set<String> applied =
                Arrays.stream(flyway.info().applied())
                        .map(MigrationInfo::getVersion)
                        .filter(Objects::nonNull)
                        .map(Object::toString)
                        .collect(Collectors.toSet());

        assertThat(applied).contains("1", "2");
    }

    @Test
    void reconciliationProcedureExists() {
        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM pg_proc WHERE proname = 'reconcile_daily_batch'",
                        Integer.class);

        assertThat(count).isEqualTo(1);
    }
}
