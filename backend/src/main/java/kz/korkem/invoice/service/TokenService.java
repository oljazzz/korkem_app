package kz.korkem.invoice.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import kz.korkem.invoice.entities.AppUser;
import kz.korkem.invoice.properties.AuthProperties;
import kz.korkem.invoice.properties.JwtProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues session JWTs. A session lasts at most {@code app.jwt.ttl-hours} from login ({@code auth_time});
 * each token expires after {@code app.auth.idle-minutes} and is renewed while the user keeps working.
 * {@code ver} is the user's token version: raising it revokes every token issued before.
 */
@Service
@RequiredArgsConstructor
public class TokenService {

    /** The account the token belongs to. Logins can be renamed or reused by someone else; ids never are. */
    public static final String USER_ID = "uid";
    /** The session, the same in every renewed token; signing out revokes it. */
    public static final String SESSION_ID = "sid";
    public static final String VERSION = "ver";
    static final String AUTH_TIME = "auth_time";
    public static final String REMEMBER = "rem";

    /** A signed token, valid until {@code expiresAt}; the session itself can be renewed until {@code endsAt}. */
    public record Session(String token, Instant issuedAt, Instant expiresAt, Instant endsAt, boolean remember) {}

    private final JwtEncoder encoder;
    private final JwtProperties jwtProps;
    private final AuthProperties authProps;
    private final Clock clock;

    /** A new session, starting now. */
    public Session start(AppUser user, boolean remember) {
        Instant now = clock.instant();
        return issue(UUID.randomUUID(), user.getId(), user.getUsername(), user.getTokenVersion(), now, now.plus(jwtProps.ttlHours(), ChronoUnit.HOURS),
                remember);
    }

    /** The same session with its idle time reset, or null when it cannot be extended any further. */
    public Session renew(Jwt jwt) {
        Instant authTime = Instant.ofEpochSecond(number(jwt, AUTH_TIME, jwt.getIssuedAt().getEpochSecond()));
        Instant endsAt = endsAt(jwt);
        if (jwt.getExpiresAt() != null && !jwt.getExpiresAt().isBefore(endsAt)) return null;
        return issue(sessionId(jwt).orElseThrow(), userId(jwt), jwt.getSubject(), (int) number(jwt, VERSION, 0), authTime, endsAt,
                Boolean.TRUE.equals(jwt.getClaimAsBoolean(REMEMBER)));
    }

    /** The token version a JWT was issued with; tokens from before versions existed count as 0. */
    public static int version(Jwt jwt) {
        return (int) number(jwt, VERSION, 0);
    }

    /** The account a JWT belongs to; 0 (nobody) for tokens from before it was recorded. */
    public static long userId(Jwt jwt) {
        return number(jwt, USER_ID, 0);
    }

    /** The session a JWT belongs to; empty for tokens from before sessions had ids. */
    public static Optional<UUID> sessionId(Jwt jwt) {
        try {
            return Optional.ofNullable(jwt.getClaimAsString(SESSION_ID)).map(UUID::fromString);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** When the session of {@code jwt} ends for good, however often it is renewed. */
    public Instant endsAt(Jwt jwt) {
        return Instant.ofEpochSecond(number(jwt, AUTH_TIME, jwt.getIssuedAt().getEpochSecond()))
                .plus(jwtProps.ttlHours(), ChronoUnit.HOURS);
    }

    private Session issue(UUID sid, long userId, String username, int version, Instant authTime, Instant endsAt, boolean remember) {
        Instant now = clock.instant();
        Instant exp = authProps.idleMinutes() > 0 ? min(now.plus(authProps.idleMinutes(), ChronoUnit.MINUTES), endsAt) : endsAt;
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(JwtProperties.ISSUER)
                .subject(username)
                .issuedAt(now)
                .expiresAt(exp)
                .claim(SESSION_ID, sid.toString())
                .claim(USER_ID, userId)
                .claim(VERSION, version)
                .claim(AUTH_TIME, authTime.getEpochSecond())
                .claim(REMEMBER, remember)
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
        return new Session(token, now, exp, endsAt, remember);
    }

    private static long number(Jwt jwt, String claim, long fallback) {
        return jwt.getClaim(claim) instanceof Number n ? n.longValue() : fallback;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
