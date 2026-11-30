package dev.baatcheet.web.message;

import dev.baatcheet.web.common.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code PUT /api/v1/rooms/{slug}/read} (05-api §2.5, T3.03): 204, the marker only moves forward.
 */
@RestController
@RequestMapping("/api/v1/rooms/{slug}/read")
class ReadController {

  private final ReadMarkerService markers;

  ReadController(ReadMarkerService markers) {
    this.markers = markers;
  }

  @PutMapping
  ResponseEntity<Void> markRead(
      @AuthenticationPrincipal Jwt token,
      @PathVariable String slug,
      @Valid @RequestBody ReadRequest request) {
    markers.markRead(CurrentUser.id(token), token.getSubject(), slug, request.lastReadMessageId());
    return ResponseEntity.noContent().build();
  }
}
