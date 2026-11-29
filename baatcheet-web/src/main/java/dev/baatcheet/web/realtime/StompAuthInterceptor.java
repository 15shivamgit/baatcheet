package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * T2.06 — authenticates the STOMP {@code CONNECT} frame (06-security §3.3).
 *
 * <p>Browsers cannot set headers on the WebSocket handshake, and tokens in query strings end up in
 * access logs, so the token travels in the {@code CONNECT} frame: {@code Authorization: Bearer
 * <jwt>}. It is validated exactly like REST tokens (signature, issuer, expiry). On success the
 * session's principal is the token (its name is the username, used for {@code /user/...}
 * destinations); on failure the client gets an {@code ERROR} frame and the connection is closed.
 *
 * <p>The {@code ERROR} frame is sent explicitly rather than by throwing: with ordered inbound
 * handling (T2.08, {@code setPreserveReceiveOrder}) Spring logs and swallows interceptor
 * exceptions, so a thrown exception would leave the client waiting forever. Spring closes the
 * connection after sending any {@code ERROR} frame.
 */
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

  private static final Logger log = LoggerFactory.getLogger(StompAuthInterceptor.class);
  private static final String BEARER = "Bearer ";

  private final JwtDecoder jwtDecoder;
  private final ObjectProvider<MessageChannel> clientOutbound; // lazy: built after interceptors

  public StompAuthInterceptor(
      JwtDecoder jwtDecoder,
      @Qualifier("clientOutboundChannel") ObjectProvider<MessageChannel> clientOutbound) {
    this.jwtDecoder = jwtDecoder;
    this.clientOutbound = clientOutbound;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    StompHeaderAccessor accessor =
        MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
    if (accessor == null || !StompCommand.CONNECT.equals(accessor.getCommand())) {
      return message;
    }
    String header = accessor.getFirstNativeHeader("Authorization");
    if (header == null || !header.startsWith(BEARER)) {
      return reject(accessor, "Missing bearer token in the CONNECT frame");
    }
    try {
      Jwt jwt = jwtDecoder.decode(header.substring(BEARER.length()).strip());
      accessor.setUser(new JwtAuthenticationToken(jwt, List.of(), jwt.getSubject()));
      return message;
    } catch (JwtException invalid) {
      log.info("Rejected STOMP CONNECT: invalid token");
      return reject(accessor, "Invalid or expired token");
    }
  }

  /** Sends {@code ERROR E_UNAUTHORIZED} to this session and drops the CONNECT frame. */
  private Message<?> reject(StompHeaderAccessor connect, String detail) {
    StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
    error.setMessage(ErrorCode.E_UNAUTHORIZED.code());
    error.setSessionId(connect.getSessionId());
    clientOutbound
        .getObject()
        .send(
            MessageBuilder.createMessage(
                detail.getBytes(StandardCharsets.UTF_8), error.getMessageHeaders()));
    return null;
  }
}
