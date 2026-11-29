package dev.baatcheet.cli;

import java.io.BufferedReader;
import java.io.Console;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.time.ZoneId;

/**
 * Entry point of the CLI client: wires the real terminal (stdin, stdout, console charset) to a
 * {@link CliClient}. The only class in this module allowed to use {@code System.in/out/err}
 * (enforced by {@code CliArchitectureTest}).
 */
public final class Main {

  private Main() {}

  public static void main(String[] args) {
    if (ClientOptions.wantsHelp(args)) {
      System.out.print(ClientOptions.USAGE);
      return;
    }
    Console console = System.console();
    boolean terminal = console != null && console.isTerminal();
    ClientOptions options;
    try {
      options = ClientOptions.parse(args, terminal);
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage());
      System.err.print(ClientOptions.USAGE);
      System.exit(2);
      return;
    }
    Charset inputCharset = console != null ? console.charset() : Charset.defaultCharset();
    BufferedReader keyboard = new BufferedReader(new InputStreamReader(System.in, inputCharset));
    Renderer renderer = new Renderer(options.color(), ZoneId.systemDefault());
    System.exit(new CliClient(options, keyboard, System.out, renderer).run());
  }
}
