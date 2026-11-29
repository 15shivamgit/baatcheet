package dev.baatcheet.web;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.11 — the web UI is served without a token, with the browser security headers of 06-security
 * §3.5; the API behind it still requires one.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class WebUiIT {

  private static final String CSP =
      "default-src 'self'; connect-src 'self'; img-src 'self' data:; style-src 'self'; "
          + "script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; "
          + "object-src 'none'";

  @Autowired private MockMvc mvc;

  private static void securityHeaders(ResultActions result) throws Exception {
    result
        .andExpect(header().string("Content-Security-Policy", CSP))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("Referrer-Policy", "no-referrer"))
        .andExpect(header().string("X-Frame-Options", "DENY"));
  }

  @Test
  @DisplayName("FR-213: the sign-in page is served at / and /index.html without a token")
  void signInPage() throws Exception {
    securityHeaders(
        mvc.perform(get("/index.html"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("id=\"login-form\""))));
    // Boot's welcome page forwards / to index.html (MockMvc records the forward, it does not follow
    // it).
    mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));
  }

  @Test
  @DisplayName("FR-213: chat page, scripts, styles, icon and the vendored STOMP client are public")
  void assets() throws Exception {
    securityHeaders(mvc.perform(get("/app.html")).andExpect(status().isOk()));
    for (String script :
        new String[] {
          "/js/api.js", "/js/realtime.js", "/js/ui.js", "/js/login.js", "/vendor/stomp.umd.min.js"
        }) {
      mvc.perform(get(script))
          .andExpect(status().isOk())
          .andExpect(header().string("Content-Type", containsString("javascript")));
    }
    mvc.perform(get("/css/app.css"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", containsString("text/css")));
    mvc.perform(get("/favicon.svg")).andExpect(status().isOk());
  }

  @Test
  @DisplayName(
      "T2.15: OpenAPI document and Swagger UI are off unless springdoc is enabled (dev profile)")
  void apiDocsOffByDefault() throws Exception {
    mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
    mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("The API stays protected (401) and carries the same headers")
  void apiStillNeedsToken() throws Exception {
    securityHeaders(mvc.perform(get("/api/v1/rooms")).andExpect(status().isUnauthorized()));
    mvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized());
  }
}
