package dev.baatcheet.tcp.stress;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Load generator for NFR-01 / NFR-03 (T1.14, docs/specs/07-testing-strategy.md §5, LT-1).
 *
 * <p>Opens N raw TCP clients (one virtual thread each for receiving and sending), spreads them over
 * R rooms and lets every client post messages at a fixed rate. Each message carries the sender's
 * {@code System.nanoTime()} and a per-sender sequence number, so receivers in the same JVM measure
 * end-to-end fan-out latency and detect lost or reordered messages. Uses only the JDK, so it runs
 * with {@code java -cp target/test-classes dev.baatcheet.tcp.stress.StressClient ...}.
 *
 * <p>Options: {@code --host=localhost --port=5555 --clients=1000 --rooms=10 --rate=1 (msg/s per
 * client) --duration=120 (s) --warmup=15 (s, latencies ignored while the JIT warms up)}.
 */
public final class StressClient {

  /** Latency histogram: 10 µs buckets up to 2 s, plus one overflow bucket. */
  private static final int BUCKET_MICROS = 10;

  private static final int BUCKETS = 200_000;

  /** Run settings. */
  public record Config(
      String host,
      int port,
      int clients,
      int rooms,
      double ratePerClient,
      Duration duration,
      Duration warmup) {

    static Config parse(String[] args) {
      String host = "localhost";
      int port = 5555;
      int clients = 1000;
      int rooms = 10;
      double rate = 1.0;
      long duration = 120;
      long warmup = 15;
      for (String arg : args) {
        String[] kv = arg.replaceFirst("^--", "").split("=", 2);
        if (kv.length != 2) {
          throw new IllegalArgumentException("Expected --key=value, got " + arg);
        }
        switch (kv[0]) {
          case "host" -> host = kv[1];
          case "port" -> port = Integer.parseInt(kv[1]);
          case "clients" -> clients = Integer.parseInt(kv[1]);
          case "rooms" -> rooms = Integer.parseInt(kv[1]);
          case "rate" -> rate = Double.parseDouble(kv[1]);
          case "duration" -> duration = Long.parseLong(kv[1]);
          case "warmup" -> warmup = Long.parseLong(kv[1]);
          default -> throw new IllegalArgumentException("Unknown option --" + kv[0]);
        }
      }
      return new Config(
          host,
          port,
          clients,
          rooms,
          rate,
          Duration.ofSeconds(duration),
          Duration.ofSeconds(warmup));
    }
  }

  /** Outcome of a run. */
  public record Result(
      Config config,
      Duration setupTime,
      long connectRetries,
      long serverErrors,
      String lastServerError,
      long messagesSent,
      long deliveriesExpected,
      long deliveriesReceived,
      long sequenceGaps,
      long latencySamples,
      double p50Millis,
      double p90Millis,
      double p99Millis,
      double p999Millis,
      double maxMillis,
      double deliveriesPerSecond) {

    /** Formats a percentile; values beyond the histogram range (2 s) are shown as ">2000". */
    private static String ms(double millis) {
      return Double.isInfinite(millis)
          ? ">" + (long) BUCKETS * BUCKET_MICROS / 1000
          : String.format(Locale.ROOT, "%.2f", millis);
    }

    public long lost() {
      return deliveriesExpected - deliveriesReceived;
    }

    public String report() {
      return String.format(
          Locale.ROOT,
          """
          clients=%d rooms=%d rate=%.2f msg/s/client duration=%ds warmup=%ds
          setup: %.1f s (connect + register + join for all clients), connect retries: %d
          messages sent:        %,d
          deliveries expected:  %,d
          deliveries received:  %,d   (lost: %,d, sequence gaps: %,d)
          ERR lines received:   %,d   (last: %s)
          throughput:           %,.0f deliveries/s
          latency (%,d samples after warm-up):
            p50=%s ms  p90=%s ms  p99=%s ms  p99.9=%s ms  max=%.2f ms
          """,
          config.clients(),
          config.rooms(),
          config.ratePerClient(),
          config.duration().toSeconds(),
          config.warmup().toSeconds(),
          setupTime.toMillis() / 1000.0,
          connectRetries,
          messagesSent,
          deliveriesExpected,
          deliveriesReceived,
          lost(),
          sequenceGaps,
          serverErrors,
          lastServerError,
          deliveriesPerSecond,
          latencySamples,
          ms(p50Millis),
          ms(p90Millis),
          ms(p99Millis),
          ms(p999Millis),
          maxMillis);
    }
  }

  private final Config config;
  private final AtomicLongArray histogram = new AtomicLongArray(BUCKETS + 1);
  private final AtomicLong maxLatencyNanos = new AtomicLong();
  private final AtomicLong received = new AtomicLong();
  private final AtomicLong gaps = new AtomicLong();
  private final AtomicLong connectRetries = new AtomicLong();
  private final AtomicLong errors = new AtomicLong();
  private volatile String lastError = "-";
  private final AtomicBoolean sending = new AtomicBoolean(true);
  private volatile long measureFromNanos = Long.MAX_VALUE;

  private StressClient(Config config) {
    this.config = config;
  }

  public static void main(String[] args) throws Exception {
    Config config = Config.parse(args);
    System.out.printf(
        Locale.ROOT,
        "Starting: %d clients, %d rooms, %.2f msg/s each, %d s (+%d s warm-up) against %s:%d%n",
        config.clients(),
        config.rooms(),
        config.ratePerClient(),
        config.duration().toSeconds(),
        config.warmup().toSeconds(),
        config.host(),
        config.port());
    System.out.print(run(config).report());
  }

  /** Runs the whole scenario and returns the measurements. */
  public static Result run(Config config) throws Exception {
    return new StressClient(config).execute();
  }

  private Result execute() throws Exception {
    List<Client> clients = new ArrayList<>(config.clients());
    for (int i = 0; i < config.clients(); i++) {
      clients.add(new Client(i, "#load-" + (i % config.rooms())));
    }
    int[] roomSize = new int[config.rooms()];
    for (int i = 0; i < config.clients(); i++) {
      roomSize[i % config.rooms()]++;
    }

    // Setup: connect, register, leave #general, join the load room. Limit concurrent connects.
    long setupStart = System.nanoTime();
    CountDownLatch ready = new CountDownLatch(config.clients());
    Semaphore connecting = new Semaphore(20);
    for (Client client : clients) {
      Thread.ofVirtual()
          .name("stress-recv-" + client.id)
          .start(() -> client.run(connecting, ready));
    }
    if (!ready.await(5, TimeUnit.MINUTES)) {
      throw new IllegalStateException(
          "Setup timed out; " + ready.getCount() + " clients not ready");
    }
    for (Client client : clients) {
      if (client.failure != null) {
        throw new IllegalStateException(
            "Client " + client.id + " failed during setup", client.failure);
      }
    }
    Duration setupTime = Duration.ofNanos(System.nanoTime() - setupStart);

    // Load: every client sends at a fixed rate, starting at a random offset to avoid bursts.
    long start = System.nanoTime();
    measureFromNanos = start + config.warmup().toNanos();
    long end = measureFromNanos + config.duration().toNanos();
    List<Thread> senders = new ArrayList<>();
    for (Client client : clients) {
      senders.add(
          Thread.ofVirtual().name("stress-send-" + client.id).start(() -> client.send(start, end)));
    }
    for (Thread sender : senders) {
      sender.join();
    }
    sending.set(false);

    // Drain: wait until nothing more arrives (or 10 s).
    long last = -1;
    for (int i = 0; i < 100 && received.get() != last; i++) {
      last = received.get();
      Thread.sleep(200);
    }

    long sent = 0;
    long expected = 0;
    for (Client client : clients) {
      sent += client.sent;
      expected += client.sent * roomSize[client.id % config.rooms()];
    }
    clients.forEach(Client::quit);

    long samples = 0;
    for (int i = 0; i <= BUCKETS; i++) {
      samples += histogram.get(i);
    }
    double seconds = (config.warmup().toNanos() + config.duration().toNanos()) / 1e9;
    return new Result(
        config,
        setupTime,
        connectRetries.get(),
        errors.get(),
        lastError,
        sent,
        expected,
        received.get(),
        gaps.get(),
        samples,
        percentile(samples, 0.50),
        percentile(samples, 0.90),
        percentile(samples, 0.99),
        percentile(samples, 0.999),
        maxLatencyNanos.get() / 1e6,
        received.get() / seconds);
  }

  /** Upper edge of the bucket that contains the given percentile, in milliseconds. */
  private double percentile(long samples, double fraction) {
    if (samples == 0) {
      return Double.NaN;
    }
    long rank = (long) Math.ceil(samples * fraction);
    long seen = 0;
    for (int i = 0; i <= BUCKETS; i++) {
      seen += histogram.get(i);
      if (seen >= rank) {
        return i == BUCKETS ? Double.POSITIVE_INFINITY : (i + 1) * BUCKET_MICROS / 1000.0;
      }
    }
    return Double.NaN;
  }

  private void record(long latencyNanos) {
    int bucket = (int) Math.min(BUCKETS, latencyNanos / 1000 / BUCKET_MICROS);
    histogram.incrementAndGet(bucket);
    maxLatencyNanos.accumulateAndGet(latencyNanos, Math::max);
  }

  /** One simulated user. */
  private final class Client {
    final int id;
    final String room;
    final String nick;
    final int[] nextSeqFrom = new int[config.clients()]; // receiver-side, per sender
    volatile Throwable failure;
    long sent;
    private Socket socket;
    private OutputStream out;

    Client(int id, String room) {
      this.id = id;
      this.room = room;
      this.nick = String.format(Locale.ROOT, "s%05d", id);
    }

    /** Setup, then receive until the socket closes. Runs on its own virtual thread. */
    void run(Semaphore connecting, CountDownLatch ready) {
      BufferedReader in;
      try {
        connecting.acquire();
        try {
          socket = connectWithRetry();
        } finally {
          connecting.release();
        }
        socket.setTcpNoDelay(true);
        out = socket.getOutputStream();
        in =
            new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        expect(in, "WELCOME ");
        line("/nick " + nick);
        expect(in, "JOINED #general " + nick);
        line("/leave #general");
        expect(in, "LEFT #general " + nick);
        line("/join " + room);
        expect(in, "JOINED " + room + " " + nick);
      } catch (Exception e) {
        failure = e;
        ready.countDown();
        return;
      }
      ready.countDown();
      receive(in);
    }

    /**
     * Windows answers a full accept backlog with an immediate RST ("connection refused") instead of
     * dropping the SYN like Linux, so real clients retry; so do we, and we count it.
     */
    private Socket connectWithRetry() throws IOException, InterruptedException {
      for (int attempt = 1; ; attempt++) {
        Socket s = new Socket();
        try {
          s.connect(new InetSocketAddress(config.host(), config.port()), 30_000);
          return s;
        } catch (ConnectException e) {
          s.close();
          if (attempt == 10) {
            throw e;
          }
          connectRetries.incrementAndGet();
          Thread.sleep(Duration.ofMillis(20L * attempt));
        }
      }
    }

    private void receive(BufferedReader in) {
      try {
        String l;
        while ((l = in.readLine()) != null) {
          if (l.startsWith("MSG ")) {
            onMessage(l);
          } else if (l.startsWith("ERR ")) {
            errors.incrementAndGet(); // e.g. E_RATE_LIMITED: the message was not sent
            lastError = l;
          }
        }
      } catch (IOException e) {
        // socket closed at the end of the run
      }
    }

    /** {@code MSG <room> <nick> <ts> L <nanos> <senderId> <seq>} */
    private void onMessage(String l) {
      long now = System.nanoTime();
      String[] p = l.split(" ");
      if (p.length != 8 || !p[4].equals("L")) {
        return;
      }
      long sentAt = Long.parseLong(p[5]);
      int sender = Integer.parseInt(p[6]);
      int seq = Integer.parseInt(p[7]);
      received.incrementAndGet();
      if (seq != nextSeqFrom[sender]) {
        gaps.incrementAndGet(); // lost or reordered
      }
      nextSeqFrom[sender] = seq + 1;
      if (sentAt >= measureFromNanos) {
        record(now - sentAt);
      }
    }

    /** Sends at a fixed rate until {@code end}. Runs on its own virtual thread. */
    void send(long start, long end) {
      long period = (long) (1e9 / config.ratePerClient());
      long next = start + ThreadLocalRandom.current().nextLong(period);
      int seq = 0;
      try {
        while (sending.get()) {
          long wait = next - System.nanoTime();
          if (wait > 0) {
            Thread.sleep(Duration.ofNanos(wait));
          }
          long now = System.nanoTime();
          if (now >= end) {
            return;
          }
          line("L " + now + " " + id + " " + seq++);
          sent++;
          next += period;
        }
      } catch (IOException | InterruptedException e) {
        failure = e;
      }
    }

    void quit() {
      try {
        line("/quit");
        socket.close();
      } catch (IOException ignored) {
        // end of run
      }
    }

    private synchronized void line(String text) throws IOException {
      out.write((text + "\n").getBytes(StandardCharsets.UTF_8));
      out.flush();
    }

    private void expect(BufferedReader in, String prefix) throws IOException {
      while (true) {
        String l = in.readLine();
        if (l == null) {
          throw new IOException("Connection closed while waiting for '" + prefix + "'");
        }
        if (l.startsWith("ERR ")) {
          throw new IOException("Server error while waiting for '" + prefix + "': " + l);
        }
        if (l.startsWith(prefix)) {
          return;
        }
      }
    }
  }
}
