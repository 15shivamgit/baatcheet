package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.baatcheet.core.ratelimit.RateLimit;
import dev.baatcheet.core.service.DefaultChatService;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * T1.12 / NFR-07 — log events carry session and nickname context, and never contain what users
 * wrote. Captures every event of the {@code dev.baatcheet} loggers, DEBUG included.
 */
class LoggingIT {

  private TcpChatServer server;
  private ListAppender<ILoggingEvent> captured;
  private Logger appLogger;
  private Level previousLevel;

  @BeforeEach
  void captureLogs() {
    LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    appLogger = context.getLogger("dev.baatcheet");
    previousLevel = appLogger.getLevel();
    appLogger.setLevel(Level.DEBUG);
    captured = new ListAppender<>();
    captured.start();
    appLogger.addAppender(captured);
  }

  @AfterEach
  void restore() {
    if (server != null) {
      server.stop();
    }
    appLogger.detachAppender(captured);
    appLogger.setLevel(previousLevel);
  }

  private List<ILoggingEvent> events() {
    synchronized (captured) { // AppenderBase.doAppend synchronizes on the appender
      return List.copyOf(captured.list);
    }
  }

  private Optional<ILoggingEvent> find(String messageStart) {
    return events().stream()
        .filter(e -> e.getFormattedMessage().startsWith(messageStart))
        .findFirst();
  }

  @Test
  @DisplayName("NFR-07: MDC has session + nickname; message, PM and quit texts are never logged")
  void logsContextButNeverContent() throws Exception {
    ServerConfig config =
        new ServerConfig(
            "127.0.0.1",
            0,
            10,
            10,
            4096,
            Duration.ofSeconds(30),
            100,
            RateLimit.UNLIMITED,
            Duration.ofSeconds(2));
    Clock clock = Clock.systemUTC();
    server =
        new TcpChatServer(
            config, new DefaultChatService(clock, config.rateLimit(), System::nanoTime), clock);
    server.start();

    try (TestClient alice = TestClient.registered(server.port(), "alice")) {
      alice.send("/join #secret-room");
      alice.expect("JOINED #secret-room alice");
      alice.send("TOP-SECRET-MESSAGE-123");
      alice.expectPrefix("MSG #secret-room alice ");
      alice.send("/msg alice PRIVATE-NOTE-456");
      alice.expectPrefix("PM alice alice ");
      alice.send("/quit QUIT-TEXT-789");
      alice.expect("BYE QUIT-TEXT-789");
      alice.expectClosed();
    }
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    while (events().stream()
        .map(ILoggingEvent::getFormattedMessage)
        .noneMatch(m -> m.startsWith("Session ") && m.endsWith(" disconnected"))) {
      assertThat(System.nanoTime()).as("waiting for the disconnect log").isLessThan(deadline);
      Thread.sleep(10);
    }

    // Context: who did what is traceable.
    ILoggingEvent registered = find("Registered as alice").orElseThrow();
    assertThat(registered.getLevel()).isEqualTo(Level.INFO);
    assertThat(registered.getMDCPropertyMap()).containsKey("session");

    assertThat(registered.getMDCPropertyMap()).containsEntry("user", "alice");
    assertThat(find("Joined #general").orElseThrow().getMDCPropertyMap())
        .containsEntry("user", "alice"); // auto-join right after /nick already has the name
    ILoggingEvent joined = find("Joined #secret-room").orElseThrow();
    assertThat(joined.getMDCPropertyMap())
        .containsEntry("user", "alice")
        .containsEntry("session", registered.getMDCPropertyMap().get("session"));
    assertThat(find("Session ")).isPresent(); // connect / closing / disconnected lines exist

    // Content: never logged, at any level.
    List<String> everything = events().stream().map(ILoggingEvent::getFormattedMessage).toList();
    assertThat(everything)
        .isNotEmpty()
        .noneMatch(m -> m.contains("TOP-SECRET"))
        .noneMatch(m -> m.contains("PRIVATE-NOTE"))
        .noneMatch(m -> m.contains("QUIT-TEXT"));
    assertThat(everything).contains("Command Say", "Command Msg", "Command Quit"); // types only
  }
}
