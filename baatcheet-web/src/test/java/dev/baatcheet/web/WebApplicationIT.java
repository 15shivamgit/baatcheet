package dev.baatcheet.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.01 — the application starts against a real PostgreSQL 18 (Testcontainers) and reports healthy.
 * Skipped where no Docker is available, and on Windows CI runners, which have Docker but cannot run
 * Linux containers; Linux CI and local runs with Docker Desktop execute it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class WebApplicationIT {

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired private Environment environment;

  private HttpResponse<String> get(String path) throws Exception {
    int port = environment.getRequiredProperty("local.server.port", Integer.class);
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  @DisplayName("T2.01: /actuator/health is UP with the database connected")
  void healthIsUp() throws Exception {
    HttpResponse<String> response = get("/actuator/health");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("\"status\":\"UP\"");
  }

  @Test
  @DisplayName("liveness and readiness probes exist for container health checks (FR-307 prep)")
  void probesAreExposed() throws Exception {
    assertThat(get("/actuator/health/liveness").statusCode()).isEqualTo(200);
    assertThat(get("/actuator/health/readiness").statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("other actuator endpoints are neither public nor exposed (401 before 404)")
  void otherActuatorEndpointsAreHidden() throws Exception {
    assertThat(get("/actuator/env").statusCode()).isEqualTo(401);
    assertThat(get("/actuator/beans").statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("T2.03 over real HTTP: 401 carries WWW-Authenticate and a Problem Details body")
  void unauthorizedOverRealHttp() throws Exception {
    HttpResponse<String> response = get("/api/v1/users/me");

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().firstValue("WWW-Authenticate"))
        .hasValueSatisfying(v -> assertThat(v).startsWith("Bearer"));
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
    assertThat(response.body()).contains("\"code\":\"E_UNAUTHORIZED\"");
  }

  @Test
  @DisplayName("request handling runs on virtual threads (spring.threads.virtual.enabled)")
  void virtualThreadsAreEnabled() {
    assertThat(environment.getProperty("spring.threads.virtual.enabled", Boolean.class)).isTrue();
  }
}
