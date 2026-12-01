package kz.korkem.invoice.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import kz.korkem.invoice.exception.TooManyRequestsException;
import kz.korkem.invoice.properties.AuthProperties;
import kz.korkem.invoice.repository.LoginAttemptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Throttles password guessing within a time window: N attempts for one login from one IP, 4×N from one IP
 * for any logins, and 10×N for one login from everywhere. The first two affect only the place the guessing
 * comes from, so knowing a colleague's login is not enough to lock them out; the last one (guessing spread
 * over many IPs) spares the IPs that login was really used from lately. Every login is treated alike
 * whether it exists or not.
 */
@Service
public class LoginAttemptService {

    private static final Duration KNOWN_IP = Duration.ofDays(30);
    private static final Duration KEEP = Duration.ofDays(1);

    private final int perPair;
    private final Duration window;
    private final Clock clock;
    private final SecretKey secret;
    private final LoginAttemptRepository attempts;

    public LoginAttemptService(AuthProperties props, Clock clock, SecretKey jwtKey, LoginAttemptRepository attempts) {
        this.perPair = props.login().maxFailures();
        this.window = Duration.ofMinutes(props.login().windowMinutes());
        this.clock = clock;
        this.secret = jwtKey;
        this.attempts = attempts;
    }

    /**
     * Counts an attempt before its password is checked, or refuses it with 429. Attempts for the same login
     * or from the same IP go through here one at a time, so many sent at once cannot all pass.
     */
    @Transactional
    public void begin(String username, String ip) {
        String key = key(username);
        String from = ip == null ? "-" : ip;
        Stream.of("login:" + key, "ip:" + from).sorted().forEach(attempts::lock);
        Instant now = clock.instant();
        Instant since = now.minus(window);
        long wait = Math.max(wait(attempts.nthLatest(key, from, since, perPair), now),
                wait(attempts.nthLatest(null, from, since, perPair * 4), now));
        long everywhere = wait(attempts.nthLatest(key, null, since, perPair * 10), now);
        if (everywhere > wait && !attempts.usedFrom(username.trim(), from, now.minus(KNOWN_IP))) wait = everywhere;
        if (wait > 0) {
            throw new TooManyRequestsException(wait, "error.auth.tooManyAttempts", String.valueOf(Math.max(1, (wait + 59) / 60)));
        }
        attempts.deleteBefore(now.minus(KEEP));
        attempts.insert(now, key, from);
    }

    /** The password was right: attempts for this login from this IP no longer count. */
    @Transactional
    public void succeeded(String username, String ip) {
        attempts.delete(key(username), ip == null ? "-" : ip);
    }

    private long wait(Instant nth, Instant now) {
        return nth == null ? 0 : Math.max(1, Duration.between(now, nth.plus(window)).toSeconds());
    }

    private String key(String username) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            return HexFormat.of().formatHex(mac.doFinal(
                    ("login-attempt:" + username.trim().toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
