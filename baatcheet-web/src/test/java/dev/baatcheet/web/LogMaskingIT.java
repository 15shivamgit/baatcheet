package dev.baatcheet.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.joran.spi.JoranException;
import dev.baatcheet.web.realtime.SessionMessaging;
import dev.baatcheet.web.realtime.StompTestClient;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.14 — NFR-07 and 06-security §3.6, on the real console output with the <b>production</b>
 * logging configuration at INFO (the rest of the suite logs WARN with {@code logback-test.xml}):
 * tokens, passwords and message content never reach the log, and the masking in {@code
 * logback-spring.xml} catches them if a library ever echoes them.
 *
 * <p>Logback is reconfigured by hand around each test: Spring Boot initializes logging only once
 * per JVM while cached test contexts stay open, so a {@code logging.config} property would be
 * ignored whenever another test ran first.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
@ExtendWith(OutputCaptureExtension.class)
class LogMaskingIT {

  private static final String FAKE_JWT =
      "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJsZWFrIn0.c2lnbmF0dXJlLXNob3VsZC1uZXZlci1sZWFr";

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;

  @BeforeEach
  void productionLogging() throws JoranException {
    configureLogback("/logback-spring.xml");
  }

  @AfterEach
  void testLogging() throws JoranException {
    configureLogback("/logback-test.xml");
  }

  private static void configureLogback(String resource) throws JoranException {
    LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    context.reset();
    JoranConfigurator configurator = new JoranConfigurator();
    configurator.setContext(context);
    configurator.doConfigure(LogMaskingIT.class.getResource(resource));
  }

  private int port() {
    return environment.getRequiredProperty("local.server.port", Integer.class);
  }

  @Test
  @DisplayName(
      "06-security §3.6: bearer tokens, JWTs and JSON passwords are masked in messages and stack traces")
  void maskingPattern(CapturedOutput output) {
    var log = LoggerFactory.getLogger("dev.baatcheet.web.LogMaskingIT");
    log.warn("header Authorization: Bearer {} from a library", FAKE_JWT);
    log.warn("bare token {} in a message", FAKE_JWT);
    log.warn("body {\"username\":\"alice\",\"password\":\"hunter2-secret\"}");
    log.error("failure", new IllegalStateException("bad header: bearer " + FAKE_JWT));

    assertThat(output.getAll())
        .contains("Authorization: Bearer ****", "\"password\":\"****\"", "bare token **** in")
        .contains("IllegalStateException: bad header: bearer ****")
        .doesNotContain(FAKE_JWT)
        .doesNotContain("c2lnbmF0dXJl")
        .doesNotContain("hunter2-secret");
  }

  @Test
  @DisplayName("NFR-07: real requests at INFO log no token, password or message content")
  void realFlows(CapturedOutput output) throws Exception {
    String username = TestUsers.newName("quiet");
    String token = TestUsers.register(mvc, username);
    mvc.perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"username\":\"%s\",\"password\":\"wrong-pass-marker-77\"}"
                        .formatted(username)))
        .andExpect(status().isUnauthorized());
    String slug = TestUsers.newName("quiet-").toLowerCase();
    mvc.perform(
            post("/api/v1/rooms")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"PUBLIC\"}".formatted(slug)))
        .andExpect(status().isCreated());

    try (StompTestClient stomp = new StompTestClient(port(), messaging, sessionMessaging)) {
      StompSession session = stomp.connect(token);
      BlockingQueue<String> acks = stomp.userQueue(session, username, "/queue/acks");
      StompTestClient.send(
          session,
          "/app/rooms/" + slug + "/messages",
          "{\"clientMsgId\":\"%s\",\"content\":\"top-secret-content-91\",\"type\":\"TEXT\"}"
              .formatted(UUID.randomUUID()));
      assertThat(StompTestClient.next(acks, Duration.ofSeconds(5))).isNotNull();
    }
    sendUndecodableFrameWithToken();

    assertThat(output.getAll())
        .as("INFO is really on (room creation is logged)")
        .contains("Room " + slug);
    assertThat(output.getAll())
        .contains("Failed to parse") // Spring logs the bad frame (only a short prefix of it)
        .doesNotContain("top-secret-content-91")
        .doesNotContain("wrong-pass-marker-77")
        .doesNotContain(TestUsers.PASSWORD)
        .doesNotContain(token)
        .doesNotContain(FAKE_JWT);
  }

  private void sendUndecodableFrameWithToken() throws Exception {
    BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    WebSocketSession raw =
        new StandardWebSocketClient()
            .execute(
                new TextWebSocketHandler() {
                  @Override
                  protected void handleTextMessage(WebSocketSession s, TextMessage message) {
                    frames.add(message.getPayload());
                  }
                },
                new WebSocketHttpHeaders(),
                URI.create("ws://localhost:" + port() + "/ws"))
            .get(5, TimeUnit.SECONDS);
    String frame = "CONNECTX\nAuthorization:Bearer %s\n\n\0".formatted(FAKE_JWT);
    raw.sendMessage(new TextMessage(frame.getBytes(StandardCharsets.UTF_8)));
    assertThat(frames.poll(5, TimeUnit.SECONDS)).startsWith("ERROR");
  }
}
