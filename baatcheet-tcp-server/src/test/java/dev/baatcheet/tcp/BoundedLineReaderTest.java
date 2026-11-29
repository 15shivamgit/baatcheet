package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.baatcheet.tcp.BoundedLineReader.Result;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T1.07 — docs/specs/07-testing-strategy.md §3 (baatcheet-tcp-server). */
class BoundedLineReaderTest {

  private static List<Result> readAll(byte[] input, int maxBytes) throws IOException {
    BoundedLineReader reader = new BoundedLineReader(new ByteArrayInputStream(input), maxBytes);
    List<Result> results = new ArrayList<>();
    Result r;
    do {
      r = reader.readLine();
      results.add(r);
    } while (!(r instanceof Result.EndOfStream));
    return results;
  }

  private static List<Result> readAll(String input, int maxBytes) throws IOException {
    return readAll(input.getBytes(StandardCharsets.UTF_8), maxBytes);
  }

  private static Result line(String text) {
    return new Result.Line(text);
  }

  private static final Result END = new Result.EndOfStream();
  private static final Result TOO_LONG = new Result.TooLong();

  @Test
  @DisplayName("LF and CRLF terminated lines; CR is stripped")
  void readsLfAndCrlf() throws IOException {
    assertThat(readAll("one\ntwo\r\nthree\n", 100))
        .containsExactly(line("one"), line("two"), line("three"), END);
  }

  @Test
  void emptyLinesAreReturnedAsEmpty() throws IOException {
    assertThat(readAll("\n\r\nx\n", 100)).containsExactly(line(""), line(""), line("x"), END);
  }

  @Test
  @DisplayName("a line of exactly the limit is accepted, one byte more is too long")
  void limitBoundary() throws IOException {
    assertThat(readAll("12345\n123456\n", 5)).containsExactly(line("12345"), TOO_LONG, END);
  }

  @Test
  @DisplayName("after an over-long line, normal lines are read again")
  void recoversAfterTooLongLine() throws IOException {
    String huge = "x".repeat(100_000);
    assertThat(readAll(huge + "\nok\n", 4096)).containsExactly(TOO_LONG, line("ok"), END);
  }

  @Test
  @DisplayName("06-security: 10 MB without a newline never buffers more than the limit")
  void neverBuffersMoreThanTheLimit() throws IOException {
    InputStream endless =
        new InputStream() {
          long remaining = 10_000_000;

          @Override
          public int read() {
            return remaining-- > 0 ? 'x' : -1;
          }

          @Override
          public int read(byte[] b, int off, int len) {
            if (remaining <= 0) {
              return -1;
            }
            int n = (int) Math.min(len, remaining);
            Arrays.fill(b, off, off + n, (byte) 'x');
            remaining -= n;
            return n;
          }
        };
    BoundedLineReader reader = new BoundedLineReader(endless, 4096);

    assertThat(reader.readLine()).isEqualTo(TOO_LONG); // reported at EOF
    assertThat(reader.readLine()).isEqualTo(END);
  }

  @Test
  @DisplayName("UTF-8 multi-byte text (Hindi, emoji) is decoded")
  void decodesUtf8() throws IOException {
    assertThat(readAll("नमस्ते 👋\n", 100)).containsExactly(line("नमस्ते 👋"), END);
  }

  @Test
  @DisplayName("invalid UTF-8 becomes U+FFFD instead of failing")
  void replacesInvalidUtf8() throws IOException {
    byte[] input = {'a', (byte) 0xFF, 'b', '\n'};
    assertThat(readAll(input, 100)).containsExactly(line("a�b"), END);
  }

  @Test
  @DisplayName("EOF in the middle of a line still delivers that line")
  void deliversUnterminatedLastLine() throws IOException {
    assertThat(readAll("first\nlast", 100)).containsExactly(line("first"), line("last"), END);
  }

  @Test
  @DisplayName("a UTF-8 byte order mark at the start of the stream is dropped, later ones are kept")
  void dropsLeadingByteOrderMark() throws IOException {
    assertThat(readAll("﻿/join #java\n﻿text\n", 100))
        .containsExactly(line("/join #java"), line("﻿text"), END);
  }

  @Test
  void emptyStreamIsImmediateEnd() throws IOException {
    assertThat(readAll("", 100)).containsExactly(END);
  }

  @Test
  void rejectsInvalidLimit() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new BoundedLineReader(new ByteArrayInputStream(new byte[0]), 0));
  }
}
