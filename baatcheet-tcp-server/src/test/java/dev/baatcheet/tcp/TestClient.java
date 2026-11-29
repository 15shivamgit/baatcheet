package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** A raw TCP client for integration tests: send lines, read and assert lines with timeouts. */
final class TestClient implements AutoCloseable {

  static final Duration TIMEOUT = Duration.ofSeconds(5);

  private final Socket socket;
  private final BufferedReader in;
  private final OutputStream out;

  private TestClient(Socket socket) throws IOException {
    this.socket = socket;
    this.in =
        new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    this.out = socket.getOutputStream();
  }

  static TestClient connect(int port) {
    return connect(port, 0);
  }

  /**
   * @param receiveBuffer socket receive buffer size, or 0 for the default
   */
  static TestClient connect(int port, int receiveBuffer) {
    try {
      Socket socket = new Socket();
      if (receiveBuffer > 0) {
        socket.setReceiveBufferSize(receiveBuffer);
      }
      socket.connect(new InetSocketAddress("127.0.0.1", port), (int) TIMEOUT.toMillis());
      return new TestClient(socket);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Connects, checks WELCOME and registers; drains the OK and JOINED lines. */
  static TestClient registered(int port, String nick) {
    TestClient c = connect(port);
    c.expect("WELCOME baatcheet 1");
    c.send("/nick " + nick);
    c.expect("OK NICK " + nick);
    c.expect("JOINED #general " + nick);
    return c;
  }

  void send(String line) {
    sendRaw((line + "\n").getBytes(StandardCharsets.UTF_8));
  }

  void sendRaw(byte[] bytes) {
    try {
      out.write(bytes);
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Next line, or null at end of stream; fails after the timeout. */
  String nextLine(Duration timeout) {
    try {
      socket.setSoTimeout((int) timeout.toMillis());
      return in.readLine();
    } catch (SocketTimeoutException e) {
      return fail("No line from server within " + timeout);
    } catch (IOException e) {
      return null; // connection reset counts as closed
    }
  }

  /** Asserts the next line equals {@code expected}. */
  void expect(String expected) {
    assertThat(nextLine(TIMEOUT)).isEqualTo(expected);
  }

  /** Asserts the next line starts with {@code prefix}; returns it. */
  String expectPrefix(String prefix) {
    String line = nextLine(TIMEOUT);
    assertThat(line).startsWith(prefix);
    return line;
  }

  /** Reads lines until one starts with {@code prefix}; returns all lines read, that one last. */
  List<String> readUntil(String prefix) {
    List<String> lines = new ArrayList<>();
    while (true) {
      String line = nextLine(TIMEOUT);
      if (line == null) {
        return fail("Connection closed before '" + prefix + "'; got " + lines);
      }
      lines.add(line);
      if (line.startsWith(prefix)) {
        return lines;
      }
    }
  }

  /** Asserts the server closes the connection (EOF) within the timeout. */
  void expectClosed() {
    String line = nextLine(TIMEOUT);
    assertThat(line).as("expected end of stream").isNull();
  }

  @Override
  public void close() {
    try {
      socket.close();
    } catch (IOException ignored) {
      // test cleanup
    }
  }
}
