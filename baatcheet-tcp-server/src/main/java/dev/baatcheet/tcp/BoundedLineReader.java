package dev.baatcheet.tcp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Reads UTF-8 lines from an untrusted stream with a hard byte limit (docs/specs/04-protocol.md
 * §1.1, 06-security.md §2.1).
 *
 * <p>{@code BufferedReader.readLine()} would happily buffer gigabytes if a client never sends a
 * newline. This reader never holds more than {@code maxBytes} of a line: once the limit is passed
 * it discards bytes up to the next {@code \n} and reports {@link Result.TooLong}, after which
 * normal lines are read again. A trailing {@code \r} is stripped (CRLF clients); invalid UTF-8 is
 * replaced with U+FFFD instead of failing; a byte order mark at the very start of the stream is
 * dropped (some Windows tools send one, and it would hide a leading {@code /}).
 *
 * <p>Not thread-safe: owned by one connection's reader thread.
 */
final class BoundedLineReader {

  /** Outcome of one {@link #readLine()} call. */
  sealed interface Result {
    /** A complete line, without its terminator. */
    record Line(String text) implements Result {}

    /** A line longer than the limit was received and discarded. */
    record TooLong() implements Result {}

    /** End of stream; no more data will arrive. */
    record EndOfStream() implements Result {}
  }

  private final InputStream in;
  private final int maxBytes;
  private final ByteArrayOutputStream line;
  private final byte[] buffer = new byte[8192];
  private int bufferPos;
  private int bufferLen;
  private boolean firstLine = true;

  BoundedLineReader(InputStream in, int maxBytes) {
    this.in = Objects.requireNonNull(in, "in");
    if (maxBytes < 1) {
      throw new IllegalArgumentException("maxBytes must be >= 1");
    }
    this.maxBytes = maxBytes;
    this.line = new ByteArrayOutputStream(Math.min(maxBytes, 1024));
  }

  /**
   * Blocks until a full line, an over-long line, or the end of the stream.
   *
   * @throws IOException from the underlying stream, including {@code SocketTimeoutException}
   */
  Result readLine() throws IOException {
    line.reset();
    boolean tooLong = false;
    while (true) {
      int b = nextByte();
      if (b < 0) {
        // EOF: deliver a final unterminated line, if any; next call reports end of stream.
        if (tooLong) {
          return new Result.TooLong();
        }
        return line.size() > 0 ? new Result.Line(decode()) : new Result.EndOfStream();
      }
      if (b == '\n') {
        return tooLong ? new Result.TooLong() : new Result.Line(decode());
      }
      if (tooLong) {
        continue; // discard until the end of this line
      }
      if (line.size() >= maxBytes) {
        tooLong = true;
        line.reset();
        continue;
      }
      line.write(b);
    }
  }

  private int nextByte() throws IOException {
    if (bufferPos == bufferLen) {
      bufferLen = in.read(buffer);
      bufferPos = 0;
      if (bufferLen <= 0) {
        bufferLen = 0;
        return -1;
      }
    }
    return buffer[bufferPos++] & 0xFF;
  }

  private String decode() {
    byte[] bytes = line.toByteArray();
    int length = bytes.length;
    if (length > 0 && bytes[length - 1] == '\r') {
      length--; // CRLF
    }
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE);
    try {
      String text = decoder.decode(ByteBuffer.wrap(bytes, 0, length)).toString();
      if (firstLine) {
        firstLine = false;
        if (text.startsWith("﻿")) {
          text = text.substring(1); // a UTF-8 byte order mark at the start of the stream
        }
      }
      return text;
    } catch (CharacterCodingException impossible) {
      throw new IllegalStateException("REPLACE decoder cannot fail", impossible);
    }
  }
}
