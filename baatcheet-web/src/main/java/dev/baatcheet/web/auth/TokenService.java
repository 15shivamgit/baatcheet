package dev.baatcheet.web.auth;

import dev.baatcheet.web.common.CurrentUser;
import dev.baatcheet.web.persistence.UserEntity;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues access tokens (06-security §3.2): HS256 JWT with {@code iss}, {@code sub} (username),
 * {@code uid} (user id), {@code iat}, {@code exp} and a unique {@code jti}. Thread-safe.
 */
@Service
public class TokenService {

  /** Claim holding the numeric user id; stable even if the username's case changes. */
  /** The user id claim; see {@link CurrentUser#USER_ID_CLAIM}. */
  public static final String USER_ID_CLAIM = CurrentUser.USER_ID_CLAIM;

  /** An encoded token and its lifetime in seconds. */
  public record Token(String value, long expiresInSeconds) {}

  private final JwtEncoder encoder;
  private final JwtProperties properties;
  private final Clock clock;

  public TokenService(JwtEncoder encoder, JwtProperties properties, Clock clock) {
    this.encoder = encoder;
    this.properties = properties;
    this.clock = clock;
  }

  public Token issue(UserEntity user) {
    Instant now = clock.instant();
    JwtClaimsSet claims =
        JwtClaimsSet.builder()
            .issuer(properties.issuer())
            .subject(user.getUsername())
            .claim(USER_ID_CLAIM, user.getId())
            .issuedAt(now)
            .expiresAt(now.plus(properties.ttl()))
            .id(UUID.randomUUID().toString())
            .build();
    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
    String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    return new Token(value, properties.ttl().toSeconds());
  }
}
