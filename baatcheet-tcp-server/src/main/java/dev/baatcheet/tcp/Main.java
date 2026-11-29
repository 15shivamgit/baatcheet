package dev.baatcheet.tcp;

import dev.baatcheet.core.service.DefaultChatService;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Starts the Baatcheet TCP server.
 *
 * <p>Usage: {@code java -jar baatcheet-tcp-server.jar [--port=5555] [--host=localhost]
 * [--config=file.properties] ...}; see {@link ServerConfig} for all settings. Ctrl+C shuts down
 * gracefully (FR-117).
 */
public final class Main {

  private static final Logger log = LoggerFactory.getLogger(Main.class);

  private Main() {}

  public static void main(String[] args) throws Exception {
    ServerConfig config;
    try {
      config = ServerConfig.load(args, System.getProperties());
    } catch (IllegalArgumentException e) {
      System.err.println("Configuration error: " + e.getMessage());
      System.exit(2);
      return;
    }
    Clock clock = Clock.systemUTC();
    DefaultChatService chat = new DefaultChatService(clock, config.rateLimit(), System::nanoTime);
    TcpChatServer server = new TcpChatServer(config, chat, clock);
    server.start();
    Runtime.getRuntime()
        .addShutdownHook(Thread.ofPlatform().name("shutdown").unstarted(server::stop));
    log.info("Press Ctrl+C to stop");
    server.awaitTermination();
  }
}
