package dev.baatcheet.web.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import dev.baatcheet.web.TestcontainersConfiguration;
import dev.baatcheet.web.persistence.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.03 — registration, login and token checks through the real security filter chain and a real
 * PostgreSQL (docs/specs/05-api.md §2.1, 06-security.md §3.1–3.2, §5).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class AuthIT {

  private static final AtomicInteger SEQ = new AtomicInteger();
  private static final String PASSWORD = "correct horse battery";

  @Autowired private MockMvc mvc;
  @Autowired private JwtEncoder jwtEncoder;
  @Autowired private JwtDecoder jwtDecoder;
  @Autowired private UserRepository users;

  /** A fresh, valid username per test (the database is shared by the whole class). */
  private static String newName() {
    return "user" + SEQ.incrementAndGet();
  }

  private ResultActions register(String username, String password, String displayName)
      throws Exception {
    String display = displayName == null ? "null" : "\"" + displayName + "\"";
    return mvc.perform(
        post("/api/v1/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "{\"username\":\"%s\",\"password\":\"%s\",\"displayName\":%s}"
                    .formatted(username, password, display)));
  }

  private ResultActions login(String username, String password) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password)));
  }

  private String tokenFor(String username) throws Exception {
    register(username, PASSWORD, null).andExpect(status().isCreated());
    String body =
        login(username, PASSWORD)
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JsonPath.read(body, "$.accessToken");
  }

  private ResultActions me(String token) throws Exception {
    return mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token));
  }

  private static void expectProblem(ResultActions result, int status, String code)
      throws Exception {
    result
        .andExpect(status().is(status))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.status").value(status))
        .andExpect(jsonPath("$.type").value("urn:baatcheet:error:" + code));
  }

  @Nested
  class Register {

    @Test
    @DisplayName("FR-201: 201 with Location and the public profile; password stored as {bcrypt}")
    void registers() throws Exception {
      String name = newName();
      register(name, PASSWORD, "  Alice \\u001B[31m ") // JSON escape for ESC
          .andExpect(status().isCreated())
          .andExpect(header().string("Location", "/api/v1/users/" + name))
          .andExpect(jsonPath("$.username").value(name))
          .andExpect(jsonPath("$.displayName").value("Alice [31m")) // sanitized and trimmed
          .andExpect(jsonPath("$.createdAt").exists())
          .andExpect(jsonPath("$.password").doesNotExist())
          .andExpect(jsonPath("$.passwordHash").doesNotExist());

      String hash = users.findByUsernameKey(name).orElseThrow().getPasswordHash();
      assertThat(hash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
    }

    @Test
    @DisplayName("display name defaults to the username")
    void displayNameDefaultsToUsername() throws Exception {
      String name = newName();
      register(name, PASSWORD, null).andExpect(jsonPath("$.displayName").value(name));
    }

    @Test
    @DisplayName("409 E_NICK_TAKEN for an existing username in any case")
    void duplicateUsername() throws Exception {
      String name = newName();
      register(name, PASSWORD, null).andExpect(status().isCreated());
      expectProblem(register(name.toUpperCase(), PASSWORD, null), 409, "E_NICK_TAKEN");
    }

    @Test
    @DisplayName("400 E_NICK_INVALID for invalid or reserved usernames")
    void invalidUsername() throws Exception {
      expectProblem(register("ab", PASSWORD, null), 400, "E_NICK_INVALID");
      expectProblem(register("1abc", PASSWORD, null), 400, "E_NICK_INVALID");
      expectProblem(register("admin", PASSWORD, null), 400, "E_NICK_INVALID");
    }

    @Test
    @DisplayName("400 E_BAD_ARGS with per-field errors for a too-short password")
    void shortPassword() throws Exception {
      expectProblem(register(newName(), "short", null), 400, "E_BAD_ARGS");
      register(newName(), "short", null).andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    @Test
    @DisplayName("400 when the password equals the username (any case)")
    void passwordEqualsUsername() throws Exception {
      String name = newName() + "xyz";
      expectProblem(register(name, name.toUpperCase(), null), 400, "E_BAD_ARGS");
    }

    @Test
    @DisplayName("400 for a display name over 40 characters, and for malformed JSON")
    void badInput() throws Exception {
      expectProblem(register(newName(), PASSWORD, "x".repeat(41)), 400, "E_BAD_ARGS");
      expectProblem(
          mvc.perform(
              post("/api/v1/auth/register")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{not json")),
          400,
          "E_BAD_ARGS");
    }
  }

  @Nested
  class Login {

    @Test
    @DisplayName("FR-202: 200 with a Bearer token valid for 60 minutes carrying iss/sub/uid/jti")
    void logsIn() throws Exception {
      String name = newName();
      register(name, PASSWORD, null);

      String body =
          login(name.toUpperCase(), PASSWORD) // usernames are case-insensitive
              .andExpect(status().isOk())
              .andExpect(jsonPath("$.tokenType").value("Bearer"))
              .andExpect(jsonPath("$.expiresIn").value(3600))
              .andExpect(jsonPath("$.user.username").value(name))
              .andReturn()
              .getResponse()
              .getContentAsString();

      Jwt jwt = jwtDecoder.decode(JsonPath.read(body, "$.accessToken"));
      assertThat(jwt.getClaimAsString("iss"))
          .isEqualTo("baatcheet"); // not a URL, so not getIssuer()
      assertThat(jwt.getSubject()).isEqualTo(name);
      assertThat(jwt.<Number>getClaim("uid").longValue())
          .isEqualTo(users.findByUsernameKey(name).orElseThrow().getId());
      assertThat(jwt.getId()).isNotBlank();
      assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()))
          .isEqualTo(Duration.ofMinutes(60));
      assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
    }

    @Test
    @DisplayName("06-security §3.1: wrong password and unknown user give identical 401 bodies")
    void uniformFailures() throws Exception {
      String name = newName();
      register(name, PASSWORD, null);

      String wrongPassword =
          login(name, "wrong password!").andReturn().getResponse().getContentAsString();
      String unknownUser =
          login("nobody" + SEQ.incrementAndGet(), PASSWORD)
              .andReturn()
              .getResponse()
              .getContentAsString();
      String invalidName = login("!!", PASSWORD).andReturn().getResponse().getContentAsString();

      expectProblem(login(name, "wrong password!"), 401, "E_UNAUTHORIZED");
      assertThat(unknownUser).isEqualTo(wrongPassword).contains("Invalid username or password");
      assertThat(invalidName).isEqualTo(wrongPassword);
    }
  }

  @Nested
  class Tokens {

    @Test
    @DisplayName("FR-203: /users/me with a valid token returns the caller")
    void meWithValidToken() throws Exception {
      String name = newName();
      me(tokenFor(name)).andExpect(status().isOk()).andExpect(jsonPath("$.username").value(name));
    }

    @Test
    @DisplayName("401 + WWW-Authenticate + Problem Details without a token")
    void noToken() throws Exception {
      var result = mvc.perform(get("/api/v1/users/me"));
      expectProblem(result, 401, "E_UNAUTHORIZED");
      result.andExpect(
          header().string("WWW-Authenticate", org.hamcrest.Matchers.startsWith("Bearer")));
    }

    @Test
    @DisplayName("06-security §5: a token whose payload was changed is rejected")
    void tamperedToken() throws Exception {
      String name = newName();
      String[] parts = tokenFor(name).split("\\.");
      String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
      String forged = payload.replace("\"sub\":\"" + name + "\"", "\"sub\":\"mallory\"");
      assertThat(forged).isNotEqualTo(payload);
      String tampered =
          parts[0]
              + "."
              + Base64.getUrlEncoder()
                  .withoutPadding()
                  .encodeToString(forged.getBytes(StandardCharsets.UTF_8))
              + "."
              + parts[2];

      expectProblem(me(tampered), 401, "E_UNAUTHORIZED");
    }

    @Test
    @DisplayName("expired tokens are rejected (beyond the 60 s clock skew)")
    void expiredToken() throws Exception {
      Instant past = Instant.now().minus(Duration.ofHours(2));
      expectProblem(
          me(sign(jwtEncoder, "baatcheet", past, past.plus(Duration.ofHours(1)))),
          401,
          "E_UNAUTHORIZED");
    }

    @Test
    @DisplayName("tokens from another issuer or signed with another secret are rejected")
    void foreignTokens() throws Exception {
      Instant now = Instant.now();
      expectProblem(me(sign(jwtEncoder, "evil", now, now.plusSeconds(600))), 401, "E_UNAUTHORIZED");

      JwtEncoder otherKey =
          new NimbusJwtEncoder(
              new ImmutableSecret<>(
                  new SecretKeySpec(
                      "another-secret-that-is-long-enough-0123456789"
                          .getBytes(StandardCharsets.UTF_8),
                      "HmacSHA256")));
      expectProblem(
          me(sign(otherKey, "baatcheet", now, now.plusSeconds(600))), 401, "E_UNAUTHORIZED");
    }

    @Test
    @DisplayName("an unsigned token (alg: none) is rejected")
    void unsignedToken() throws Exception {
      Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
      long exp = Instant.now().plusSeconds(600).getEpochSecond();
      String header = b64.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
      String payload =
          b64.encodeToString(
              ("{\"iss\":\"baatcheet\",\"sub\":\"admin\",\"uid\":1,\"exp\":" + exp + "}")
                  .getBytes(StandardCharsets.UTF_8));
      expectProblem(me(header + "." + payload + "."), 401, "E_UNAUTHORIZED");
    }

    @Test
    @DisplayName("health probes are public; other endpoints are not")
    void publicAndProtectedEndpoints() throws Exception {
      mvc.perform(get("/actuator/health")).andExpect(status().isOk());
      mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
      mvc.perform(get("/api/v1/users/someone")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("public profile by username; 404 E_NO_SUCH_USER for unknown names")
    void profileByUsername() throws Exception {
      String name = newName();
      String token = tokenFor(name);
      mvc.perform(
              get("/api/v1/users/" + name.toUpperCase()).header("Authorization", "Bearer " + token))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.username").value(name));
      expectProblem(
          mvc.perform(
              get("/api/v1/users/zed" + SEQ.incrementAndGet())
                  .header("Authorization", "Bearer " + token)),
          404,
          "E_NO_SUCH_USER");
    }

    private static String sign(
        JwtEncoder encoder, String issuer, Instant issuedAt, Instant expiresAt) {
      JwtClaimsSet claims =
          JwtClaimsSet.builder()
              .issuer(issuer)
              .subject("someone")
              .claim("uid", 1L)
              .issuedAt(issuedAt)
              .expiresAt(expiresAt)
              .build();
      return encoder
          .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
          .getTokenValue();
    }
  }
}
