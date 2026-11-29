package dev.baatcheet.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.15 — Phase 2 Definition of Done: every endpoint appears in the OpenAPI document / Swagger UI
 * when springdoc is enabled (as in the dev profile). Disabled by default: {@code WebUiIT}.
 */
@SpringBootTest(
    properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class OpenApiIT {

  @Autowired private MockMvc mvc;

  @Test
  @DisplayName("every REST endpoint of 05-api §2 is documented, with the Bearer JWT scheme")
  void everyEndpointIsDocumented() throws Exception {
    String json =
        mvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    Map<String, Object> paths = JsonPath.read(json, "$.paths");
    assertThat(paths)
        .containsKeys(
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/users/me",
            "/api/v1/users/{username}",
            "/api/v1/rooms",
            "/api/v1/rooms/{slug}",
            "/api/v1/rooms/{slug}/members",
            "/api/v1/rooms/{slug}/members/me",
            "/api/v1/rooms/{slug}/members/{username}",
            "/api/v1/rooms/{slug}/messages",
            "/api/v1/dm",
            "/api/v1/dm/{username}");
    assertThat(JsonPath.<String>read(json, "$.info.title")).isEqualTo("Baatcheet API");
    assertThat(JsonPath.<String>read(json, "$.components.securitySchemes.bearer-jwt.scheme"))
        .isEqualTo("bearer");
  }

  @Test
  @DisplayName("Swagger UI is served (dev profile); only its pages allow inline styles")
  void swaggerUi() throws Exception {
    mvc.perform(get("/swagger-ui/index.html"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Security-Policy", containsString("style-src 'self' 'unsafe-inline'")))
        .andExpect(
            header().string("Content-Security-Policy", containsString("script-src 'self';")));
    mvc.perform(get("/index.html"))
        .andExpect(header().string("Content-Security-Policy", containsString("style-src 'self';")));
  }
}
