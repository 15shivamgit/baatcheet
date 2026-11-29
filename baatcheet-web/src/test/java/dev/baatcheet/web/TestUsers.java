package dev.baatcheet.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Creates users and access tokens through the real API, for integration tests. */
public final class TestUsers {

  public static final String PASSWORD = "correct horse battery";
  private static final AtomicInteger SEQ = new AtomicInteger();

  private TestUsers() {}

  /** A fresh, valid, unique username (tests share one database). */
  public static String newName(String prefix) {
    return prefix + SEQ.incrementAndGet();
  }

  /** Registers {@code username} and returns a Bearer token for it. */
  public static String register(MockMvc mvc, String username) throws Exception {
    mvc.perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, PASSWORD)))
        .andExpect(status().isCreated());
    String body =
        mvc.perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, PASSWORD)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JsonPath.read(body, "$.accessToken");
  }
}
