package dev.baatcheet.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T2.11 — static checks of the web UI files (06-security §3.5, 04-protocol §3.4 rule 5). These
 * rules keep the UI compatible with the strict Content-Security-Policy and free of HTML injection
 * sinks.
 */
class StaticUiTest {

  private static final Path STATIC = Path.of("src/main/resources/static");

  private static List<Path> files(String glob) throws IOException {
    var matcher = STATIC.getFileSystem().getPathMatcher("glob:" + glob);
    try (Stream<Path> paths = Files.walk(STATIC)) {
      return paths
          .filter(Files::isRegularFile)
          .filter(p -> !p.startsWith(STATIC.resolve("vendor")))
          .filter(p -> matcher.matches(STATIC.relativize(p)))
          .toList();
    }
  }

  @Test
  @DisplayName("04-protocol §3.4 rule 5: our JavaScript never uses HTML-parsing or eval-like APIs")
  void noHtmlInjectionSinks() throws IOException {
    Pattern forbidden =
        Pattern.compile(
            "\\.innerHTML|\\.outerHTML|insertAdjacentHTML|document\\.write|\\beval\\s*\\("
                + "|new\\s+Function\\s*\\(|createContextualFragment");
    List<Path> scripts = files("js/*.js");
    assertThat(scripts).isNotEmpty();
    for (Path script : scripts) {
      Matcher m = forbidden.matcher(Files.readString(script));
      assertThat(m.find()).as("%s uses %s", script, safeGroup(m)).isFalse();
    }
  }

  @Test
  @DisplayName("06-security §3.5: pages have no inline scripts, inline styles or inline handlers")
  void pagesAreCspCompatible() throws IOException {
    Pattern inlineScript =
        Pattern.compile("<script(?![^>]*\\bsrc=)[^>]*>", Pattern.CASE_INSENSITIVE);
    Pattern inlineStyle = Pattern.compile("<style|\\sstyle\\s*=", Pattern.CASE_INSENSITIVE);
    Pattern inlineHandler = Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);
    Pattern remote = Pattern.compile("(src|href)\\s*=\\s*\"(https?:)?//", Pattern.CASE_INSENSITIVE);
    List<Path> pages = files("*.html");
    assertThat(pages)
        .extracting(p -> p.getFileName().toString())
        .contains("index.html", "app.html");
    for (Path page : pages) {
      String html = Files.readString(page);
      assertThat(inlineScript.matcher(html).find()).as("%s: inline <script>", page).isFalse();
      assertThat(inlineStyle.matcher(html).find()).as("%s: inline style", page).isFalse();
      assertThat(inlineHandler.matcher(html).find()).as("%s: inline on* handler", page).isFalse();
      assertThat(remote.matcher(html).find()).as("%s: remote resource", page).isFalse();
    }
  }

  @Test
  @DisplayName(
      "06-security §3.5: the vendored STOMP client matches the hash recorded in vendor/README.md")
  void vendoredFileMatchesRecordedHash() throws Exception {
    Path vendor = STATIC.resolve("vendor");
    String readme = Files.readString(vendor.resolve("README.md"));
    Matcher recorded =
        Pattern.compile("SHA-256 of `stomp\\.umd\\.min\\.js`: `([0-9a-f]{64})`").matcher(readme);
    assertThat(recorded.find()).as("hash recorded in README").isTrue();

    byte[] digest =
        MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(vendor.resolve("stomp.umd.min.js")));
    assertThat(HexFormat.of().formatHex(digest)).isEqualTo(recorded.group(1));
  }

  private static String safeGroup(Matcher m) {
    try {
      return m.group();
    } catch (IllegalStateException noMatch) {
      return "";
    }
  }
}
