package dev.baatcheet.web.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import dev.baatcheet.web.realtime.SessionMessaging;
import dev.baatcheet.web.realtime.StompTestClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.13 — the flood tests of 06-security §5 with the limits of 05-api §3 (the rest of the suite
 * runs with raised limits).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "baatcheet.rate-limits.login-per-minute=5",
      "baatcheet.rate-limits.register-per-hour=10",
      "baatcheet.rate-limits.rest-per-minute=60",
      "baatcheet.rate-limits.chat-burst=10",
      "baatcheet.rate-limits.chat-per-second=5"
    })
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class RateLimitIT {

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;

  private StompTestClient stomp;

  @BeforeEach
  void client() {
    stomp =
        new StompTestClient(
            environment.getRequiredProperty("local.server.port", Integer.class),
            messaging,
            sessionMessaging);
  }

  @AfterEach
  void close() {
    stomp.close();
  }

  private ResultActions login(String username, String password, String clientIp) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/login")
            .with(request -> {
              request.setRemoteAddr(clientIp);
              return request;
            })
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password)));
  }

  private static void tooManyRequests(ResultActions result) throws Exception {
    result
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.code").value("E_RATE_LIMITED"))
        .andExpect(jsonPath("$.type").value("urn:baatcheet:error:E_RATE_LIMITED"));
  }

  @Test
  @DisplayName(
      "06-security §5: flood 100 messages in 1 s -> about 10 accepted, the rest E_RATE_LIMITED")
  void chatFlood() throws Exception {
    String name = TestUsers.newName("flood");
    String token = TestUsers.register(mvc, name);
    String slug = TestUsers.newName("flood-").toLowerCase();
    mvc.perform(
            post("/api/v1/rooms")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"PUBLIC\"}".formatted(slug)))
        .andExpect(status().isCreated());
    StompSession session = stomp.connect(token);
    BlockingQueue<String> acks = stomp.userQueue(session, name, "/queue/acks");
    BlockingQueue<String> errors = stomp.userQueue(session, name, "/queue/errors");

    Set<String> sent = new HashSet<>();
    for (int i = 0; i < 100; i++) {
      String id = UUID.randomUUID().toString();
      sent.add(id);
      StompTestClient.send(
          session,
          "/app/rooms/" + slug + "/messages",
          "{\"clientMsgId\":\"%s\",\"content\":\"flood %d\",\"type\":\"TEXT\"}".formatted(id, i));
    }

    List<String> acked = new ArrayList<>();
    List<String> limited = new ArrayList<>();
    long deadline = System.nanoTime() + StompTestClient.WAIT.multipliedBy(2).toNanos();
    while (acked.size() + limited.size() < 100 && System.nanoTime() < deadline) {
      String ack = StompTestClient.next(acks, Duration.ofMillis(20));
      if (ack != null) {
        acked.add(JsonPath.read(ack, "$.clientMsgId"));
      }
      String error = StompTestClient.next(errors, Duration.ofMillis(20));
      if (error != null) {
        assertThat(JsonPath.<String>read(error, "$.code")).isEqualTo("E_RATE_LIMITED");
        limited.add(JsonPath.read(error, "$.clientMsgId"));
      }
    }
    assertThat(acked.size() + limited.size()).as("every message got an answer").isEqualTo(100);
    // Burst of 10 plus whatever refilled at 5/s while the 100 frames were processed.
    assertThat(acked).hasSizeBetween(10, 16);
    assertThat(limited).hasSize(100 - acked.size());
    assertThat(new HashSet<>(acked)).doesNotContainAnyElementsOf(limited);
    assertThat(sent).containsAll(acked).containsAll(limited);
    assertThat(session.isConnected()).as("the connection stays open").isTrue();
  }

  @Test
  @DisplayName(
      "06-security §5: login with a wrong password 6x in a minute -> 6th is 429 with Retry-After")
  void loginBruteForce() throws Exception {
    String name = TestUsers.newName("victim");
    TestUsers.register(mvc, name); // one successful login from 127.0.0.1
    String attacker = "203.0.113.7";

    for (int i = 0; i < 5; i++) {
      login(name, "wrong password " + i, attacker).andExpect(status().isUnauthorized());
    }
    tooManyRequests(login(name, "wrong password 6", attacker));
    // Every attempt counts: even the right password waits now, from that address.
    tooManyRequests(login(name.toUpperCase(), TestUsers.PASSWORD, attacker));
    // The real user, from their own address, is not locked out.
    login(name, TestUsers.PASSWORD, "198.51.100.20").andExpect(status().isOk());
  }

  @Test
  @DisplayName("05-api §3: 10 registrations per hour per address; the 11th is 429")
  void registrationFlood() throws Exception {
    String address = "192.0.2.44";
    for (int i = 0; i <= 10; i++) {
      ResultActions result =
          mvc.perform(
              post("/api/v1/auth/register")
                  .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                  })
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      "{\"username\":\"%s\",\"password\":\"%s\"}"
                          .formatted(TestUsers.newName("bulk"), TestUsers.PASSWORD)));
      if (i < 10) {
        result.andExpect(status().isCreated());
      } else {
        tooManyRequests(result);
      }
    }
  }

  @Test
  @DisplayName("05-api §3: 60 REST calls per minute per user; the 61st is 429; others unaffected")
  void restLimitPerUser() throws Exception {
    String busy = TestUsers.register(mvc, TestUsers.newName("busy"));
    String calm = TestUsers.register(mvc, TestUsers.newName("calm"));
    for (int i = 0; i < 60; i++) {
      mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + busy))
          .andExpect(status().isOk());
    }
    tooManyRequests(mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + busy)));
    mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + calm))
        .andExpect(status().isOk());
    // Static files and health checks are never limited.
    mvc.perform(get("/index.html")).andExpect(status().isOk());
  }
}
