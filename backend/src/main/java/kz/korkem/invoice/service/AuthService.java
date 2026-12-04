package kz.korkem.invoice.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import kz.korkem.invoice.domain.PasswordPolicy;
import kz.korkem.invoice.dto.UserDtos.UserDto;
import kz.korkem.invoice.entities.AppUser;
import kz.korkem.invoice.enums.AuditAction;
import kz.korkem.invoice.enums.AuditEntityType;
import kz.korkem.invoice.enums.LoginFailure;
import kz.korkem.invoice.exception.TwoFactorRequiredException;
import kz.korkem.invoice.exception.BadRequestException;
import kz.korkem.invoice.exception.NotFoundException;
import kz.korkem.invoice.exception.TooManyRequestsException;
import kz.korkem.invoice.mapper.UserMapper;
import kz.korkem.invoice.repository.AppUserRepository;
import kz.korkem.invoice.repository.RevokedSessionRepository;
import kz.korkem.invoice.util.Snapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Login (with throttling), signing out, a user's own password change and ending all of their sessions.
 * Every login, failed or not, goes to the audit log. How the token reaches the browser is the controller's job.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    /** A started session and who it belongs to. */
    public record Login(TokenService.Session session, UserDto user) {}

    private final AuthenticationManager authManager;
    private final TokenService tokens;
    private final LoginAttemptService attempts;
    private final AppUserRepository users;
    private final RevokedSessionRepository revoked;
    private final JwtDecoder decoder;
    private final UserMapper mapper;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final TwoFactorService twoFactor;
    private final TransactionTemplate tx;
    private final Clock clock;

    public Login login(String username, String password, String code, boolean remember, String ip) {
        String name = username.trim();
        throttle(name, ip);
        Authentication auth;
        try {
            auth = authManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(name, password));
        } catch (AuthenticationException e) {
            failed(users.findByUsernameIgnoreCase(name));
            throw e;
        }
        AppUser user = users.findByUsernameIgnoreCase(auth.getName()).orElseThrow();
        if (user.isTotpEnabled()) {
            // The attempt counted above stays counted until the whole login succeeds: guessing the code
            // is throttled like guessing the password
            if (code == null || code.isBlank()) throw new TwoFactorRequiredException("error.totp.required");
            if (!Boolean.TRUE.equals(tx.execute(s -> twoFactor.accept(users.findById(user.getId()).orElseThrow(), code)))) {
                failed(Optional.of(user), LoginFailure.BAD_CODE);
                throw new TwoFactorRequiredException("error.totp.wrong");
            }
        }
        attempts.succeeded(name, ip);
        // "Remember me" is noted only when ticked: most logins would otherwise carry a "no"
        audit.session(AuditAction.LOGIN, user.getUsername(), user.getId(), Snapshot.of().put("remember", remember ? true : null));
        return new Login(tokens.start(user, remember), mapper.toDto(user));
    }

    /** Ends the session {@code token} belongs to; a missing, foreign or expired token is nothing to end. */
    public void logout(String token) {
        if (token == null) return;
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException e) {
            return;
        }
        Optional<UUID> sid = TokenService.sessionId(jwt);
        if (sid.isEmpty()) return;
        Instant now = clock.instant();
        tx.executeWithoutResult(s -> {
            revoked.deleteExpired(now);
            revoked.revoke(sid.get(), tokens.endsAt(jwt));
        });
    }

    /**
     * Replaces the user's password after checking the current one. Every other session of theirs ends;
     * the returned one replaces the session making the request. The checks run outside the transaction:
     * they write through connections of their own, and holding one meanwhile could exhaust the pool.
     */
    public Login changePassword(String username, String currentPassword, String newPassword, boolean remember, String ip) {
        throttle(username, ip);
        AppUser known = find(username);
        if (!encoder.matches(currentPassword, known.getPasswordHash())) {
            // Counts as a failed login: a stolen session must not become a way to guess the password
            failed(Optional.of(known));
            throw new BadRequestException("error.password.wrongCurrent");
        }
        attempts.succeeded(username, ip);
        if (encoder.matches(newPassword, known.getPasswordHash())) {
            throw new BadRequestException("error.password.same");
        }
        PasswordPolicy.check(newPassword, known.getUsername());
        String hash = encoder.encode(newPassword);
        return tx.execute(s -> {
            AppUser u = find(username);
            Snapshot before = mapper.audit(u);
            u.setPasswordHash(hash);
            u.setPasswordChangedAt(clock.instant());
            u.setMustChangePassword(false);
            u.revokeTokens();
            audit.updated(AuditEntityType.USER, u.getId(), u.getUsername(), before, mapper.audit(u).put("password", "***"));
            return new Login(tokens.start(u, remember), mapper.toDto(u));
        });
    }

    /** Ends every session of {@code username}, on every device, including the current one. */
    @Transactional
    public void signOutEverywhere(String username) {
        AppUser u = find(username);
        u.revokeTokens();
        audit.event(AuditAction.LOGOUT_ALL, AuditEntityType.USER, u.getId(), u.getUsername(), Snapshot.of());
    }

    private AppUser find(String username) {
        return users.findByUsernameIgnoreCase(username).orElseThrow(() -> new NotFoundException("error.user.notFound"));
    }

    private void throttle(String username, String ip) {
        try {
            attempts.begin(username, ip);
        } catch (TooManyRequestsException e) {
            // LOGIN_ALERT: deploy/cloud-run/audit-export.sh emails on it. Not what was typed: it may be a password
            log.warn("LOGIN_ALERT a login from {} refused: too many failed attempts", ip);
            throw e;
        }
    }

    /**
     * Records a failed login. For an unknown login nothing identifying is stored (people sometimes type
     * their password into the login field).
     */
    private void failed(Optional<AppUser> user) {
        failed(user, user.isEmpty() ? LoginFailure.UNKNOWN_USER
                : user.get().isActive() ? LoginFailure.BAD_PASSWORD : LoginFailure.DISABLED);
    }

    private void failed(Optional<AppUser> user, LoginFailure reason) {
        audit.session(AuditAction.LOGIN_FAILED, user.map(AppUser::getUsername).orElse(null),
                user.map(AppUser::getId).orElse(null), Snapshot.of().put("reason", reason));
    }
}
