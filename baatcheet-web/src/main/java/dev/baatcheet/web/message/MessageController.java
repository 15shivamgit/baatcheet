package dev.baatcheet.web.message;

import dev.baatcheet.web.common.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Message history (05-api §2.3, FR-208), for rooms and DMs alike. Sending goes over STOMP.
 *
 * <ul>
 *   <li>no cursor: the newest page;
 *   <li>{@code before=<id>}: older messages, newest first (scrolling up);
 *   <li>{@code after=<id>}: newer messages, oldest first (filling the gap after a reconnect).
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/rooms/{slug}/messages")
class MessageController {

  private final MessageService messages;

  MessageController(MessageService messages) {
    this.messages = messages;
  }

  @GetMapping
  MessagePage history(
      @AuthenticationPrincipal Jwt token,
      @PathVariable String slug,
      @RequestParam(required = false) Long before,
      @RequestParam(required = false) Long after,
      @RequestParam(defaultValue = "" + MessageService.DEFAULT_PAGE_SIZE) int limit) {
    return messages.history(CurrentUser.id(token), slug, before, after, limit);
  }
}
