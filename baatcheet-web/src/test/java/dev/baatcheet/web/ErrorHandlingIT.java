package dev.baatcheet.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.realtime.SessionMessaging;
import dev.baatcheet.web.realtime.StompTestClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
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
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.12 — every error a web client can cause, in the documented format (05-api §1, 04-protocol
 * §1.4, §3.3): status, {@code code}, URN {@code type}, reason-phrase {@code title} and {@code
 * application/problem+json} for REST; {@code ErrorEvent}s or {@code ERROR} frames for STOMP.
 *
 * <p>Codes covered elsewhere: {@code E_MESSAGE_INVALID} over STOMP ({@code MessagingIT}), the
 * TCP-only codes ({@code TcpServerIT} and the core tests); {@code E_RATE_LIMITED} (REST 429 and
 * STOMP) in {@code RateLimitIT}. Two test-only controllers below throw on purpose.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import({
  TestcontainersConfiguration.class,
  ErrorHandlingIT.FailingRestController.class,
  ErrorHandlingIT.FailingStompController.class
})
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class ErrorHandlingIT {

  private static final String SECRET = "db password is hunter2";

  /** Throws on purpose: an unexpected failure must not leak its message. */
  @RestController
  static class FailingRestController {
    @GetMapping("/api/v1/test-only/boom")
    public String boom() {
      throw new IllegalStateException(SECRET);
    }
  }

  @Controller
  static class FailingStompController {
    @MessageMapping("/test-only/boom")
    public void boom() {
      throw new IllegalStateException(SECRET);
    }

    @MessageMapping("/test-only/forbidden")
    public void forbidden() {
      throw new ChatException(ErrorCode.E_FORBIDDEN, "Not for you");
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;

  private String token;
  private String username;
  private StompTestClient stomp;

  @BeforeEach
  void setUp() throws Exception {
    username = TestUsers.newName("err");
    token = TestUsers.register(mvc, username);
    stomp = new StompTestClient(port(), messaging, sessionMessaging);
  }

  @AfterEach
  void tearDown() {
    stomp.close();
  }

  private int port() {
    return environment.getRequiredProperty("local.server.port", Integer.class);
  }

  private ResultActions as(String bearer, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.header("Authorization", "Bearer " + bearer));
  }

  /** The documented error format, for any status and code. */
  private static ResultActions problem(ResultActions result, int status, String code, String title)
      throws Exception {
    return result
        .andExpect(status().is(status))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(status))
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.type").value("urn:baatcheet:error:" + code))
        .andExpect(jsonPath("$.title").value(title))
        .andExpect(jsonPath("$.detail").isNotEmpty());
  }

  private String createRoom(String bearer, String type) throws Exception {
    String slug = TestUsers.newName("err-").toLowerCase();
    as(
            bearer,
            post("/api/v1/rooms")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"%s\"}".formatted(slug, type)))
        .andExpect(status().isCreated());
    return slug;
  }

  // ---- REST: rule errors (ChatException) ----

  @Test
  @DisplayName(
      "400 E_BAD_ARGS: validation errors list each field; malformed JSON; wrong parameter type")
  void badArgs() throws Exception {
    problem(
            as(token, post("/api/v1/rooms").contentType(MediaType.APPLICATION_JSON).content("{}")),
            400,
            "E_BAD_ARGS",
            "Bad Request")
        .andExpect(jsonPath("$.errors[*].field").isNotEmpty());
    problem(
        as(token, post("/api/v1/rooms").contentType(MediaType.APPLICATION_JSON).content("{nope")),
        400,
        "E_BAD_ARGS",
        "Bad Request");
    problem(
        as(token, get("/api/v1/rooms/general/messages?limit=abc")),
        400,
        "E_BAD_ARGS",
        "Bad Request");
    problem(
        as(token, post("/api/v1/rooms").contentType(MediaType.APPLICATION_JSON)),
        400,
        "E_BAD_ARGS",
        "Bad Request"); // no body at all
  }

  @Test
  @DisplayName("400 E_NICK_INVALID and E_ROOM_INVALID")
  void invalidNames() throws Exception {
    problem(
        mvc.perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"1abc\",\"password\":\"long enough pw\"}")),
        400,
        "E_NICK_INVALID",
        "Bad Request");
    problem(
        as(
            token,
            post("/api/v1/rooms")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"-x\",\"name\":\"x\",\"type\":\"PUBLIC\"}")),
        400,
        "E_ROOM_INVALID",
        "Bad Request");
  }

  @Test
  @DisplayName("401 E_UNAUTHORIZED with WWW-Authenticate: no token, bad token, wrong password")
  void unauthorized() throws Exception {
    problem(mvc.perform(get("/api/v1/users/me")), 401, "E_UNAUTHORIZED", "Unauthorized")
        .andExpect(header().exists("WWW-Authenticate"));
    problem(as("not-a-jwt", get("/api/v1/users/me")), 401, "E_UNAUTHORIZED", "Unauthorized");
    problem(
        mvc.perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"username\":\"%s\",\"password\":\"wrong password\"}".formatted(username))),
        401,
        "E_UNAUTHORIZED",
        "Unauthorized");
  }

  @Test
  @DisplayName("403 E_FORBIDDEN and E_NOT_IN_ROOM")
  void forbidden() throws Exception {
    String owner = TestUsers.register(mvc, TestUsers.newName("owner"));
    String slug = createRoom(owner, "PUBLIC");
    problem(
        as(token, put("/api/v1/rooms/" + slug + "/members/" + username)),
        403,
        "E_FORBIDDEN",
        "Forbidden");
    problem(
        as(token, get("/api/v1/rooms/" + slug + "/members")), 403, "E_NOT_IN_ROOM", "Forbidden");
  }

  @Test
  @DisplayName("404 E_ROOM_NOT_FOUND, E_NO_SUCH_USER, and E_NOT_FOUND for unknown endpoints")
  void notFound() throws Exception {
    problem(as(token, get("/api/v1/rooms/no-such-room")), 404, "E_ROOM_NOT_FOUND", "Not Found");
    problem(as(token, get("/api/v1/users/nobody_here")), 404, "E_NO_SUCH_USER", "Not Found");
    problem(as(token, get("/api/v1/does-not-exist")), 404, "E_NOT_FOUND", "Not Found")
        .andExpect(jsonPath("$.detail").value("No such endpoint"));
    // Without a token, an unknown endpoint is still 401: security runs first, nothing is revealed.
    problem(mvc.perform(get("/api/v1/does-not-exist")), 401, "E_UNAUTHORIZED", "Unauthorized");
  }

  @Test
  @DisplayName("409 E_NICK_TAKEN and E_ROOM_EXISTS")
  void conflicts() throws Exception {
    problem(
        mvc.perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"username\":\"%s\",\"password\":\"long enough pw\"}"
                        .formatted(username.toUpperCase()))),
        409,
        "E_NICK_TAKEN",
        "Conflict");
    String slug = createRoom(token, "PUBLIC");
    problem(
        as(
            token,
            post("/api/v1/rooms")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"PUBLIC\"}".formatted(slug))),
        409,
        "E_ROOM_EXISTS",
        "Conflict");
  }

  // ---- REST: framework errors and the unexpected ----

  @Test
  @DisplayName("405 and 415 keep their status, with code E_BAD_ARGS (and an Allow header)")
  void frameworkErrors() throws Exception {
    problem(as(token, delete("/api/v1/dm")), 405, "E_BAD_ARGS", "Method Not Allowed")
        .andExpect(header().exists("Allow"));
    problem(
        as(token, post("/api/v1/rooms").contentType(MediaType.TEXT_PLAIN).content("hi")),
        415,
        "E_BAD_ARGS",
        "Unsupported Media Type");
  }

  @Test
  @DisplayName("500 E_INTERNAL: a fixed message, the exception text is never sent to the client")
  void internalError() throws Exception {
    problem(as(token, get("/api/v1/test-only/boom")), 500, "E_INTERNAL", "Internal Server Error")
        .andExpect(jsonPath("$.detail").value("Internal server error"))
        .andExpect(content().string(not(containsString("hunter2"))));
  }

  // ---- STOMP ----

  @Test
  @DisplayName("STOMP: unknown /app destination -> E_NOT_FOUND; the connection stays open")
  void unknownStompDestination() throws Exception {
    StompSession session = stomp.connect(token);
    BlockingQueue<String> errors = stomp.userQueue(session, username, "/queue/errors");

    StompTestClient.send(session, "/app/no/such/thing", "{}");

    String error = StompTestClient.next(errors);
    assertThat(JsonPath.<String>read(error, "$.code")).isEqualTo("E_NOT_FOUND");
    assertThat(session.isConnected()).isTrue();
  }

  @Test
  @DisplayName("STOMP: an unexpected failure -> E_INTERNAL without details; a rule -> its code")
  void stompHandlerErrors() throws Exception {
    StompSession session = stomp.connect(token);
    BlockingQueue<String> errors = stomp.userQueue(session, username, "/queue/errors");

    StompTestClient.send(session, "/app/test-only/boom", "{}");
    String internal = StompTestClient.next(errors);
    assertThat(JsonPath.<String>read(internal, "$.code")).isEqualTo("E_INTERNAL");
    assertThat(internal).doesNotContain("hunter2");

    StompTestClient.send(session, "/app/test-only/forbidden", "{}");
    String forbidden = StompTestClient.next(errors);
    assertThat(JsonPath.<String>read(forbidden, "$.code")).isEqualTo("E_FORBIDDEN");
    assertThat(JsonPath.<String>read(forbidden, "$.message")).isEqualTo("Not for you");
    assertThat(session.isConnected()).isTrue();
  }

  @Test
  @DisplayName("STOMP: an undecodable frame -> ERROR frame with E_BAD_ARGS, then the server closes")
  void malformedFrame() throws Exception {
    BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    BlockingQueue<CloseStatus> closed = new LinkedBlockingQueue<>();
    WebSocketSession raw =
        new StandardWebSocketClient()
            .execute(
                new TextWebSocketHandler() {
                  @Override
                  protected void handleTextMessage(WebSocketSession s, TextMessage message) {
                    frames.add(message.getPayload());
                  }

                  @Override
                  public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
                    closed.add(status);
                  }
                },
                new WebSocketHttpHeaders(),
                java.net.URI.create("ws://localhost:" + port() + "/ws"))
            .get(5, TimeUnit.SECONDS);

    raw.sendMessage(new TextMessage("HELLO\nnot: stomp\n\n\0".getBytes(StandardCharsets.UTF_8)));

    String frame = frames.poll(5, TimeUnit.SECONDS);
    assertThat(frame).startsWith("ERROR\n").contains("message:E_BAD_ARGS");
    assertThat(closed.poll(5, TimeUnit.SECONDS)).isNotNull();
  }
}
