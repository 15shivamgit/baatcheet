package dev.baatcheet.tcp;

import dev.baatcheet.core.ratelimit.RateLimit;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

/**
 * TCP server settings (docs/specs/02-architecture.md §4.5).
 *
 * <p>Resolved in layers, later wins: built-in defaults → optional file given by {@code
 * --config=path} → JVM system properties {@code -Dbaatcheet.port=6000} → command-line arguments
 * {@code --port=6000}. Unknown keys and invalid values fail fast with a clear message, so typos are
 * caught at startup. Thread-safe (immutable).
 */
public record ServerConfig(
    String host,
    int port,
    int maxConnections,
    int maxConnectionsPerIp,
    int maxLineBytes,
    Duration idleTimeout,
    int outboundQueueCapacity,
    RateLimit rateLimit,
    Duration shutdownGrace) {

  private static final String PREFIX = "baatcheet.";
  private static final String LOGGING_PREFIX = "baatcheet.log.";

  /** Defaults; keys without the {@code baatcheet.} prefix. Insertion order is used in errors. */
  private static final Map<String, String> DEFAULTS = defaults();

  public ServerConfig {
    Objects.requireNonNull(host, "host");
    Objects.requireNonNull(idleTimeout, "idleTimeout");
    Objects.requireNonNull(rateLimit, "rateLimit");
    Objects.requireNonNull(shutdownGrace, "shutdownGrace");
    require(port >= 0 && port <= 65_535, "port must be 0-65535");
    require(maxConnections >= 1, "max-connections must be >= 1");
    require(maxConnectionsPerIp >= 1, "max-connections-per-ip must be >= 1");
    require(maxLineBytes >= 64, "max-line-bytes must be >= 64");
    require(!idleTimeout.isNegative() && !idleTimeout.isZero(), "idle-timeout must be > 0");
    require(outboundQueueCapacity >= 2, "outbound-queue-capacity must be >= 2");
    require(!shutdownGrace.isNegative(), "shutdown-grace must be >= 0");
  }

  /** The defaults, without any overrides. */
  public static ServerConfig defaultConfig() {
    return fromMap(DEFAULTS);
  }

  /**
   * Resolves the configuration from all layers.
   *
   * @param args command-line arguments such as {@code --port=6000} or {@code --config=file}
   * @param systemProperties usually {@code System.getProperties()}; only {@code baatcheet.*} keys
   *     are used
   * @throws IllegalArgumentException for unknown keys, malformed arguments or invalid values
   */
  public static ServerConfig load(String[] args, Properties systemProperties) {
    Map<String, String> cli = parseArgs(args);
    Map<String, String> values = new LinkedHashMap<>(DEFAULTS);

    String configFile = cli.remove("config");
    if (configFile != null) {
      putAll(values, readFile(Path.of(configFile)), "file " + configFile);
    }
    Map<String, String> fromSystem = new LinkedHashMap<>();
    for (String name : systemProperties.stringPropertyNames()) {
      // baatcheet.log.* belongs to the logging configuration (logback.xml), not to the server.
      if (name.startsWith(PREFIX) && !name.startsWith(LOGGING_PREFIX)) {
        fromSystem.put(name.substring(PREFIX.length()), systemProperties.getProperty(name));
      }
    }
    putAll(values, fromSystem, "system properties");
    putAll(values, cli, "command line");
    return fromMap(values);
  }

  private static Map<String, String> parseArgs(String[] args) {
    Map<String, String> result = new LinkedHashMap<>();
    for (String arg : args) {
      int eq = arg.indexOf('=');
      if (!arg.startsWith("--") || eq < 3) {
        throw new IllegalArgumentException(
            "Arguments must look like --key=value, got '" + arg + "'");
      }
      result.put(arg.substring(2, eq), arg.substring(eq + 1));
    }
    return result;
  }

  private static Map<String, String> readFile(Path file) {
    Properties props = new Properties();
    try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      props.load(reader);
    } catch (IOException e) {
      throw new IllegalArgumentException("Cannot read config file " + file + ": " + e.getMessage());
    }
    Map<String, String> result = new LinkedHashMap<>();
    for (String name : props.stringPropertyNames()) {
      String key = name.startsWith(PREFIX) ? name.substring(PREFIX.length()) : name;
      result.put(key, props.getProperty(name));
    }
    return result;
  }

  private static void putAll(Map<String, String> target, Map<String, String> source, String from) {
    for (Map.Entry<String, String> e : source.entrySet()) {
      if (!DEFAULTS.containsKey(e.getKey())) {
        throw new IllegalArgumentException(
            "Unknown setting '%s' in %s. Known settings: %s"
                .formatted(e.getKey(), from, String.join(", ", DEFAULTS.keySet())));
      }
      target.put(e.getKey(), e.getValue().strip());
    }
  }

  private static ServerConfig fromMap(Map<String, String> v) {
    return new ServerConfig(
        v.get("host"),
        integer(v, "port"),
        integer(v, "max-connections"),
        integer(v, "max-connections-per-ip"),
        integer(v, "max-line-bytes"),
        Duration.ofMillis(integer(v, "idle-timeout-millis")),
        integer(v, "outbound-queue-capacity"),
        new RateLimit(integer(v, "rate.burst"), integer(v, "rate.per-second")),
        Duration.ofMillis(integer(v, "shutdown-grace-millis")));
  }

  private static int integer(Map<String, String> values, String key) {
    String raw = values.get(key);
    try {
      return Integer.parseInt(raw);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(
          "Setting '%s' must be a whole number, got '%s'".formatted(key, raw));
    }
  }

  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new IllegalArgumentException(message);
    }
  }

  private static Map<String, String> defaults() {
    Map<String, String> d = new LinkedHashMap<>();
    d.put("host", "localhost"); // Phase 1 has no TLS/auth: local only unless explicitly opened
    d.put("port", "5555");
    d.put("max-connections", "10000");
    d.put("max-connections-per-ip", "20");
    d.put("max-line-bytes", "4096");
    d.put("idle-timeout-millis", "300000");
    d.put("outbound-queue-capacity", "1000");
    d.put("rate.burst", "10");
    d.put("rate.per-second", "5");
    d.put("shutdown-grace-millis", "5000");
    return Collections.unmodifiableMap(d);
  }
}
