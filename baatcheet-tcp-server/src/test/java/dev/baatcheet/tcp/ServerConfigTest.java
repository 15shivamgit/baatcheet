package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.baatcheet.core.ratelimit.RateLimit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** T1.06 — configuration layering and validation (docs/specs/02-architecture.md §4.5). */
class ServerConfigTest {

  private static ServerConfig load(Properties system, String... args) {
    return ServerConfig.load(args, system);
  }

  @Test
  @DisplayName("defaults match the spec")
  void defaults() {
    ServerConfig c = load(new Properties());

    assertThat(c).isEqualTo(ServerConfig.defaultConfig());
    assertThat(c.host()).isEqualTo("localhost");
    assertThat(c.port()).isEqualTo(5555);
    assertThat(c.maxConnections()).isEqualTo(10_000);
    assertThat(c.maxConnectionsPerIp()).isEqualTo(20);
    assertThat(c.maxLineBytes()).isEqualTo(4096);
    assertThat(c.idleTimeout()).isEqualTo(Duration.ofMinutes(5));
    assertThat(c.outboundQueueCapacity()).isEqualTo(1000);
    assertThat(c.rateLimit()).isEqualTo(RateLimit.DEFAULT);
    assertThat(c.shutdownGrace()).isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  @DisplayName("layers: file < system properties < command line")
  void laterLayersWin(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("baatcheet.properties");
    Files.writeString(
        file, "baatcheet.port=6001\nmax-connections=50\nrate.burst=3\nhost=0.0.0.0\n");
    Properties system = new Properties();
    system.setProperty("baatcheet.port", "6002");
    system.setProperty("baatcheet.max-connections-per-ip", "7");
    system.setProperty("java.version", "ignored, not ours");

    ServerConfig c = load(system, "--config=" + file, "--port=6003", "--idle-timeout-millis=1500");

    assertThat(c.port()).isEqualTo(6003); // CLI beats system property beats file
    assertThat(c.maxConnections()).isEqualTo(50); // from file
    assertThat(c.maxConnectionsPerIp()).isEqualTo(7); // from system property
    assertThat(c.rateLimit()).isEqualTo(new RateLimit(3, 5));
    assertThat(c.host()).isEqualTo("0.0.0.0");
    assertThat(c.idleTimeout()).isEqualTo(Duration.ofMillis(1500));
  }

  @Test
  @DisplayName("unknown keys fail fast and list the known settings (catches typos)")
  void unknownKeysFail() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--prot=6000"))
        .withMessageContaining("Unknown setting 'prot' in command line")
        .withMessageContaining("port");

    Properties system = new Properties();
    system.setProperty("baatcheet.colour", "blue");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(system))
        .withMessageContaining("system properties");
  }

  @Test
  @DisplayName("baatcheet.log.* system properties belong to logging and are ignored here")
  void loggingPropertiesAreNotServerSettings() {
    Properties system = new Properties();
    system.setProperty("baatcheet.log.dir", "/var/log/baatcheet"); // found in manual testing
    assertThat(load(system)).isEqualTo(ServerConfig.defaultConfig());
  }

  @Test
  void malformedArgumentsFail() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "port=6000"))
        .withMessageContaining("--key=value");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--port=lots"))
        .withMessage("Setting 'port' must be a whole number, got 'lots'");
  }

  @Test
  void invalidValuesFail() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--port=70000"))
        .withMessageContaining("port");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--max-line-bytes=10"))
        .withMessageContaining("max-line-bytes");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--idle-timeout-millis=0"))
        .withMessageContaining("idle-timeout");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--rate.per-second=0"));
  }

  @Test
  void missingConfigFileFails(@TempDir Path dir) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> load(new Properties(), "--config=" + dir.resolve("nope.properties")))
        .withMessageContaining("Cannot read config file");
  }
}
