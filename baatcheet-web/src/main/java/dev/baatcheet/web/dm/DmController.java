package dev.baatcheet.web.dm;

import dev.baatcheet.web.common.CurrentUser;
import dev.baatcheet.web.room.RoomDto;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Direct messages REST API (05-api §2.4). DM history uses the normal room endpoints with the DM's
 * slug; sending goes over STOMP ({@code /app/dm/{username}/messages}).
 */
@RestController
@RequestMapping("/api/v1/dm")
class DmController {

  private final DmService dms;

  DmController(DmService dms) {
    this.dms = dms;
  }

  /** Get-or-create; always 200 because the call is idempotent. */
  @PutMapping("/{username}")
  RoomDto open(@AuthenticationPrincipal Jwt token, @PathVariable String username) {
    return dms.openAsDto(CurrentUser.id(token), username);
  }

  @GetMapping
  List<RoomDto> list(@AuthenticationPrincipal Jwt token) {
    return dms.list(CurrentUser.id(token));
  }
}
