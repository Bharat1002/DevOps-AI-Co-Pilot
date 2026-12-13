package com.copilot.migration;

import com.copilot.common.web.CorrelationIdFilter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("test")
class FlywayMigrationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    @LocalServerPort
    private int port;

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final Set<String> EXPECTED_TABLES = Set.of(
            "users",
            "refresh_tokens",
            "workspaces",
            "workspace_members",
            "projects",
            "audit_events",
            "integrations",
            "repositories",
            "pipeline_mappings",
            "webhook_deliveries",
            "idempotency_keys",
            "pipeline_executions",
            "pipeline_stage_executions",
            "outbox_events",
            "environments",
            "deployments",
            "deployment_health_checks",
            "metric_snapshots",
            "investigations",
            "investigation_evidence",
            "ai_analyses",
            "ai_config_drafts",
            "assistant_queries"
    );

    @Test
    void flywayAppliesAllSixMigrationsAndCreatesAll23Tables() {
        var applied = flyway.info().applied();
        assertThat(applied).hasSize(6);
        assertThat(flyway.info().pending()).isEmpty();

        List<String> actualTables = jdbcTemplate.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """,
                String.class
        );

        assertThat(actualTables).containsExactlyInAnyOrderElementsOf(EXPECTED_TABLES);
    }

    @Test
    void nativePostgres18UuidV7PrimaryKeysAndPartialDeploymentLockWork() {
        UUID userId = jdbcTemplate.queryForObject(
                """
                INSERT INTO users (email, display_name, password_hash)
                VALUES ('m1-test@copilot.dev', 'M1 Test User', '$2a$10$placeholderhashvalue')
                RETURNING id
                """,
                UUID.class
        );
        assertThat(userId).isNotNull();
        assertThat(userId.version()).isEqualTo(7);

        UUID workspaceId = jdbcTemplate.queryForObject(
                """
                INSERT INTO workspaces (name, slug, owner_user_id)
                VALUES ('Demo Workspace', 'demo-ws-m1', ?)
                RETURNING id
                """,
                UUID.class,
                userId
        );
        UUID projectId = jdbcTemplate.queryForObject(
                """
                INSERT INTO projects (workspace_id, name, slug)
                VALUES (?, 'Sample App', 'sample-app')
                RETURNING id
                """,
                UUID.class,
                workspaceId
        );
        UUID envId = jdbcTemplate.queryForObject(
                """
                INSERT INTO environments (workspace_id, project_id, name, target_type)
                VALUES (?, ?, 'STAGING', 'DOCKER')
                RETURNING id
                """,
                UUID.class,
                workspaceId,
                projectId
        );

        // First active deployment succeeds
        jdbcTemplate.update(
                """
                INSERT INTO deployments (workspace_id, project_id, environment_id, image_repository, image_tag, image_digest, status)
                VALUES (?, ?, ?, 'registry:5000/sample-app', 'abc123', 'sha256:1111', 'DEPLOYING')
                """,
                workspaceId, projectId, envId
        );

        // Second concurrent active deployment in same environment must fail unique partial index
        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO deployments (workspace_id, project_id, environment_id, image_repository, image_tag, image_digest, status)
                VALUES (?, ?, ?, 'registry:5000/sample-app', 'def456', 'sha256:2222', 'VERIFYING')
                """,
                workspaceId, projectId, envId
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void actuatorHealthOpenApiAndSystemInfoReturn200WithCorrelationId() {
        RestClient client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .build();

        ResponseEntity<String> health = client.get()
                .uri("/actuator/health")
                .retrieve()
                .toEntity(String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"status\":\"UP\"");
        assertThat(health.getHeaders().getFirst(CorrelationIdFilter.CORRELATION_ID_HEADER)).isNotBlank();

        ResponseEntity<String> apiDocs = client.get()
                .uri("/v3/api-docs")
                .retrieve()
                .toEntity(String.class);
        assertThat(apiDocs.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(apiDocs.getBody()).contains("\"openapi\":\"3.1.");
        assertThat(apiDocs.getBody()).contains("/api/v1/system/info");

        String customCorrId = "m1-corr-" + UUID.randomUUID();
        ResponseEntity<String> sysInfo = client.get()
                .uri("/api/v1/system/info")
                .header(CorrelationIdFilter.CORRELATION_ID_HEADER, customCorrId)
                .retrieve()
                .toEntity(String.class);
        assertThat(sysInfo.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sysInfo.getHeaders().getFirst(CorrelationIdFilter.CORRELATION_ID_HEADER)).isEqualTo(customCorrId);
        assertThat(sysInfo.getBody()).contains(customCorrId);
    }
}
