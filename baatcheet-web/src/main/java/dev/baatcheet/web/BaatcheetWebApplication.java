package dev.baatcheet.web;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Phase 2 web chat (docs/specs/02-architecture.md §5): REST + WebSocket/STOMP on Spring Boot, chat
 * rules from {@code baatcheet-core}, persistence in PostgreSQL.
 *
 * <p>Run locally with {@code .\mvnw.cmd -pl baatcheet-web spring-boot:run
 * -Dspring-boot.run.profiles=dev}: the dev profile starts PostgreSQL from {@code compose.yaml}.
 */
@SpringBootApplication
public class BaatcheetWebApplication {

  public static void main(String[] args) {
    // The server runs in UTC (02-architecture §7). Besides consistency, the PostgreSQL driver sends
    // the JVM zone to the database, and PostgreSQL 18 rejects legacy IDs such as "Asia/Calcutta".
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    SpringApplication.run(BaatcheetWebApplication.class, args);
  }
}
