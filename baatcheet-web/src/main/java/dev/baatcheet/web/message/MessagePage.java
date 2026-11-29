package dev.baatcheet.web.message;

import java.util.List;

/**
 * One history page (05-api §2.3): items newest-first for {@code before}, oldest-first for {@code
 * after}. {@code nextCursor} is passed back as {@code before=} (or {@code after=}); it is null when
 * there are no more messages in that direction — also when the last page is exactly full.
 */
public record MessagePage(List<MessageDto> items, Long nextCursor) {

  public MessagePage {
    items = List.copyOf(items);
  }
}
