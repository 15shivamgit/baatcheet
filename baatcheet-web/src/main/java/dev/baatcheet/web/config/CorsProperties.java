package dev.baatcheet.web.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Browser origins allowed to open the WebSocket (and, later, call the API cross-origin)
 * (04-protocol §3.1, 06-security §3.3). A wildcard is refused: any page on the internet could
 * otherwise connect using a visitor's browser.
 *
 * @param allowedOrigins exact origins, e.g. {@code http://localhost:8080}
 */
@ConfigurationProperties("baatcheet.cors")
public record CorsProperties(@DefaultValue("http://localhost:8080") List<String> allowedOrigins) {

  public CorsProperties {
    allowedOrigins = List.copyOf(allowedOrigins);
    if (allowedOrigins.isEmpty() || allowedOrigins.stream().anyMatch(o -> o.contains("*"))) {
      throw new IllegalStateException(
          "baatcheet.cors.allowed-origins must list exact origins; wildcards are not allowed");
    }
  }
}
