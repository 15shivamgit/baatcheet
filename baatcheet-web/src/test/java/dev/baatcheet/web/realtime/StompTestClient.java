package dev.baatcheet.web.realtime;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

/**
 * A real STOMP client for integration tests: connects with a token, subscribes and waits until a
 * subscription is live (they register asynchronously), sends JSON, and reads JSON frames. Payloads
 * stay raw bytes; tests parse the JSON themselves.
 */
public final class StompTestClient implements AutoCloseable {

  public static final Duration WAIT = Duration.ofSeconds(5);
  public static final Duration QUIET = Duration.ofSeconds(1);

  private final String url;
  private final SimpMessagingTemplate messaging;
  private final SessionMessaging sessionMessaging;
  private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
  private final WebSocketStompClient client;
  private final List<StompSession> sessions = new ArrayList<>();

  public StompTestClient(
      int port, SimpMessagingTemplate messaging, SessionMessaging sessionMessaging) {
    this.url = "ws://localhost:" + port + "/ws";
    this.messaging = messaging;
    this.sessionMessaging = sessionMessaging;
    scheduler.initialize();
    client = new WebSocketStompClient(new StandardWebSocketClient());
    client.setMessageConverter(new SimpleMessageConverter());
    client.setTaskScheduler(scheduler);
  }

  public StompSession connect(String token) throws Exception {
    StompHeaders headers = new StompHeaders();
    headers.add("Authorization", "Bearer " + token);
    StompSession session =
        client
            .connectAsync(url, new WebSocketHttpHeaders(), headers, new Quiet())
            .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    sessions.add(session);
    return session;
  }

  /** Subscribes to the caller's {@code /user/queue/<name>} and waits until it is live. */
  public BlockingQueue<String> userQueue(StompSession session, String username, String queue)
      throws Exception {
    return live(
        session, "/user" + queue, () -> sessionMessaging.toAllSessions(username, queue, "probe"));
  }

  /** Subscribes to a topic and waits until it is live. */
  public BlockingQueue<String> topic(StompSession session, String topic) throws Exception {
    return live(session, topic, () -> messaging.convertAndSend(topic, "probe"));
  }

  /** Subscribes without waiting (for subscriptions that are expected to be refused). */
  public static BlockingQueue<String> subscribe(StompSession session, String destination) {
    BlockingQueue<String> received = new LinkedBlockingQueue<>();
    session.subscribe(
        destination,
        new StompFrameHandler() {
          @Override
          public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
          }

          @Override
          public void handleFrame(StompHeaders headers, Object payload) {
            received.add(new String((byte[]) payload, StandardCharsets.UTF_8));
          }
        });
    return received;
  }

  public static void send(StompSession session, String destination, String json) {
    StompHeaders headers = new StompHeaders();
    headers.setDestination(destination);
    headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
    session.send(headers, json.getBytes(StandardCharsets.UTF_8));
  }

  /** The next JSON frame (late probes are skipped), or null if none arrives within {@code wait}. */
  public static String next(BlockingQueue<String> queue, Duration wait) throws Exception {
    long deadline = System.nanoTime() + wait.toNanos();
    long left;
    while ((left = deadline - System.nanoTime()) > 0) {
      String frame = queue.poll(left, TimeUnit.NANOSECONDS);
      if (frame != null && frame.startsWith("{")) {
        return frame;
      }
    }
    return null;
  }

  /** The next JSON frame; fails if none arrives within {@link #WAIT}. */
  public static String next(BlockingQueue<String> queue) throws Exception {
    String frame = next(queue, WAIT);
    if (frame == null) {
      throw new AssertionError("no frame within " + WAIT);
    }
    return frame;
  }

  @Override
  public void close() {
    sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
    scheduler.shutdown();
  }

  private static BlockingQueue<String> live(
      StompSession session, String destination, Runnable probe) throws Exception {
    BlockingQueue<String> queue = subscribe(session, destination);
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      probe.run();
      if (queue.poll(100, TimeUnit.MILLISECONDS) != null) {
        return queue;
      }
    }
    throw new AssertionError("subscription to " + destination + " never became live");
  }

  private static final class Quiet extends StompSessionHandlerAdapter {
    @Override
    public Type getPayloadType(StompHeaders headers) {
      return byte[].class;
    }
  }
}
