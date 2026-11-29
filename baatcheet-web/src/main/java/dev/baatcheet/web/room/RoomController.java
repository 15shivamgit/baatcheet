package dev.baatcheet.web.room;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.common.CurrentUser;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rooms REST API (05-api §2.2). Thin: identity from the token, rules in {@link RoomService}. {@code
 * members/me} cannot clash with a username: "me" is too short to be one.
 */
@RestController
@RequestMapping("/api/v1/rooms")
class RoomController {

  private final RoomService rooms;

  RoomController(RoomService rooms) {
    this.rooms = rooms;
  }

  @GetMapping
  List<RoomDto> list(
      @AuthenticationPrincipal Jwt token, @RequestParam(defaultValue = "joined") String scope) {
    RoomService.Scope parsed =
        switch (scope.toLowerCase(Locale.ROOT)) {
          case "joined" -> RoomService.Scope.JOINED;
          case "public" -> RoomService.Scope.PUBLIC;
          default ->
              throw new ChatException(ErrorCode.E_BAD_ARGS, "scope must be joined or public");
        };
    return rooms.list(CurrentUser.id(token), parsed);
  }

  @PostMapping
  ResponseEntity<RoomDto> create(
      @AuthenticationPrincipal Jwt token, @Valid @RequestBody CreateRoomRequest request) {
    RoomDto room = rooms.create(CurrentUser.id(token), request);
    return ResponseEntity.created(URI.create("/api/v1/rooms/" + room.slug())).body(room);
  }

  @GetMapping("/{slug}")
  RoomDto get(@AuthenticationPrincipal Jwt token, @PathVariable String slug) {
    return rooms.get(CurrentUser.id(token), slug);
  }

  @PutMapping("/{slug}/members/me")
  ResponseEntity<Void> join(@AuthenticationPrincipal Jwt token, @PathVariable String slug) {
    rooms.join(CurrentUser.id(token), slug);
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/{slug}/members/me")
  ResponseEntity<Void> leave(@AuthenticationPrincipal Jwt token, @PathVariable String slug) {
    rooms.leave(CurrentUser.id(token), slug);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/{slug}/members")
  List<MemberDto> members(@AuthenticationPrincipal Jwt token, @PathVariable String slug) {
    return rooms.members(CurrentUser.id(token), slug);
  }

  @PutMapping("/{slug}/members/{username}")
  ResponseEntity<Void> addMember(
      @AuthenticationPrincipal Jwt token,
      @PathVariable String slug,
      @PathVariable String username) {
    rooms.addMember(CurrentUser.id(token), slug, username);
    return ResponseEntity.noContent().build();
  }

  @DeleteMapping("/{slug}/members/{username}")
  ResponseEntity<Void> removeMember(
      @AuthenticationPrincipal Jwt token,
      @PathVariable String slug,
      @PathVariable String username) {
    rooms.removeMember(CurrentUser.id(token), slug, username);
    return ResponseEntity.noContent().build();
  }
}
