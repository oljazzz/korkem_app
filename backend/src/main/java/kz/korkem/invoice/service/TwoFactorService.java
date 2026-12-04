package kz.korkem.invoice.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import kz.korkem.invoice.dto.UserDtos.RecoveryCodes;
import kz.korkem.invoice.dto.UserDtos.TotpSetup;
import kz.korkem.invoice.entities.AppUser;
import kz.korkem.invoice.enums.AuditAction;
import kz.korkem.invoice.enums.AuditEntityType;
import kz.korkem.invoice.exception.BadRequestException;
import kz.korkem.invoice.exception.NotFoundException;
import kz.korkem.invoice.mapper.UserMapper;
import kz.korkem.invoice.repository.AppUserRepository;
import kz.korkem.invoice.security.TotpCipher;
import kz.korkem.invoice.util.Snapshot;
import kz.korkem.invoice.util.Totp;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-step login: after the password, a code from an authenticator app (or a one-time recovery code).
 * A user turns it on for themselves (setup, then a first code proves the app has the key); an admin can
 * only turn it off for someone who lost their phone, which also ends that user's sessions.
 */
@Service
@RequiredArgsConstructor
public class TwoFactorService {

    static final String ISSUER = "Körkem";
    static final int RECOVERY_CODES = 8;
    /** No 0/o, 1/l/i: recovery codes are read off paper. */
    private static final String RECOVERY_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository users;
    private final TotpCipher cipher;
    private final PasswordEncoder encoder;
    private final UserMapper mapper;
    private final AuditService audit;
    private final Clock clock;

    /** A new key for the app; it counts only after {@link #enable} with a code made from it. */
    @Transactional
    public TotpSetup setup(String username) {
        AppUser u = find(username);
        if (u.isTotpEnabled()) throw new BadRequestException("error.totp.alreadyOn");
        String secret = Totp.newSecret();
        u.setTotpSecret(cipher.encrypt(secret));
        return new TotpSetup(secret, Totp.uri(ISSUER, u.getUsername(), secret));
    }

    /** Turns two-step login on once {@code code} shows the app has the key; returns the recovery codes. */
    @Transactional
    public RecoveryCodes enable(String username, String code) {
        AppUser u = find(username);
        if (u.isTotpEnabled()) throw new BadRequestException("error.totp.alreadyOn");
        if (u.getTotpSecret() == null) throw new BadRequestException("error.totp.noSetup");
        OptionalLong step = Totp.verify(cipher.decrypt(u.getTotpSecret()), code, clock.instant(), null);
        if (step.isEmpty()) throw new BadRequestException("error.totp.wrong");
        var before = mapper.audit(u);
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) codes.add(recoveryCode());
        u.setTotpEnabled(true);
        u.setTotpLastStep(step.getAsLong());
        u.setTotpRecovery(String.join("\n", codes.stream().map(TwoFactorService::hash).toList()));
        audit.updated(AuditEntityType.USER, u.getId(), u.getUsername(), before, mapper.audit(u));
        return new RecoveryCodes(codes);
    }

    /** The user turns it off: their password and a current code (or a recovery code) prove it is them. */
    @Transactional
    public void disable(String username, String password, String code) {
        AppUser u = find(username);
        if (!u.isTotpEnabled()) return;
        if (!encoder.matches(password, u.getPasswordHash())) throw new BadRequestException("error.password.wrongCurrent");
        if (!accept(u, code)) throw new BadRequestException("error.totp.wrong");
        var before = mapper.audit(u);
        u.clearTotp();
        audit.updated(AuditEntityType.USER, u.getId(), u.getUsername(), before, mapper.audit(u));
    }

    /** An admin turns it off for {@code id} (a lost phone); their sessions end too. */
    @Transactional
    public void reset(Long id) {
        AppUser u = users.findById(id).orElseThrow(() -> new NotFoundException("error.user.notFound"));
        if (!u.isTotpEnabled() && u.getTotpSecret() == null) return;
        var before = mapper.audit(u);
        u.clearTotp();
        u.revokeTokens();
        audit.updated(AuditEntityType.USER, u.getId(), u.getUsername(), before, mapper.audit(u));
        audit.event(AuditAction.LOGOUT_ALL, AuditEntityType.USER, id, u.getUsername(), Snapshot.of());
    }

    /**
     * Whether {@code code} opens a login for {@code u}: a fresh app code, or an unused recovery code
     * (which is then used up). Call inside a transaction: it records what was used.
     */
    public boolean accept(AppUser u, String code) {
        if (code == null || code.isBlank()) return false;
        OptionalLong step = Totp.verify(cipher.decrypt(u.getTotpSecret()), code, clock.instant(), u.getTotpLastStep());
        if (step.isPresent()) {
            u.setTotpLastStep(step.getAsLong());
            return true;
        }
        String typed = hash(normalize(code));
        List<String> left = new ArrayList<>(u.getTotpRecovery() == null ? List.of()
                : Arrays.asList(u.getTotpRecovery().split("\n")));
        boolean found = false;
        for (int i = 0; i < left.size(); i++) {
            if (MessageDigest.isEqual(left.get(i).getBytes(StandardCharsets.US_ASCII), typed.getBytes(StandardCharsets.US_ASCII))) {
                left.remove(i);
                found = true;
                break;
            }
        }
        if (!found) return false;
        u.setTotpRecovery(left.isEmpty() ? null : String.join("\n", left));
        audit.event(AuditAction.UPDATE, AuditEntityType.USER, u.getId(), u.getUsername(),
                Snapshot.of().put("recoveryCodeUsed", true).put("recoveryCodesLeft", left.size()));
        return true;
    }

    private AppUser find(String username) {
        return users.findByUsernameIgnoreCase(username).orElseThrow(() -> new NotFoundException("error.user.notFound"));
    }

    private static String recoveryCode() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i == 5) s.append('-');
            s.append(RECOVERY_ALPHABET.charAt(RANDOM.nextInt(RECOVERY_ALPHABET.length())));
        }
        return s.toString();
    }

    /** Recovery codes are matched without case, spaces or dashes. */
    private static String normalize(String code) {
        return code.replaceAll("[\\s-]", "").toLowerCase(Locale.ROOT);
    }

    /** 50 random bits per code: a plain hash is enough (no dictionary to try), and it is fast to check. */
    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(normalize(code).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
