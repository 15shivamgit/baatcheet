package dev.baatcheet.tcp.stress;

import static org.assertj.core.api.Assertions.assertThat;

import dev.baatcheet.core.ratelimit.RateLimit;
import dev.baatcheet.core.service.DefaultChatService;
import dev.baatcheet.tcp.ServerConfig;
import dev.baatcheet.tcp.TcpChatServer;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T1.14 — a small, fast version of the stress test that runs in every build, so the load tool keeps
 * working and basic delivery guarantees (NFR-04) are checked under concurrent load. The full run
 * (1,000 clients) is documented in docs/reports/.
 */
class StressSmokeIT {

  @Test
  @DisplayName(
      "NFR-04 under load: 40 clients x 4 rooms x 5 msg/s -> nothing lost, nothing reordered")
  void smallLoadDeliversEverythingInOrder() throws Exception {
    ServerConfig config =
        new ServerConfig(
            "127.0.0.1",
            0,
            1000,
            1000, // all clients share one IP
            4096,
            Duration.ofSeconds(60),
            1000,
            RateLimit.DEFAULT, // 5 msg/s is within the default limit
            Duration.ofSeconds(2));
    Clock clock = Clock.systemUTC();
    try (TcpChatServer server =
        new TcpChatServer(
            config, new DefaultChatService(clock, config.rateLimit(), System::nanoTime), clock)) {
      server.start();

      StressClient.Result result =
          StressClient.run(
              new StressClient.Config(
                  "127.0.0.1",
                  server.port(),
                  40,
                  4,
                  5.0,
                  Duration.ofSeconds(3),
                  Duration.ofSeconds(1)));

      assertThat(result.messagesSent()).isGreaterThan(500); // ~40 x 5 x 4 s
      assertThat(result.deliveriesReceived()).isEqualTo(result.deliveriesExpected());
      assertThat(result.lost()).isZero();
      assertThat(result.sequenceGaps()).isZero();
      assertThat(result.latencySamples()).isPositive();
      assertThat(result.p99Millis()).isLessThan(1_000); // sanity only; real numbers in the report
      assertThat(result.report()).contains("deliveries received");
    }
  }
}
