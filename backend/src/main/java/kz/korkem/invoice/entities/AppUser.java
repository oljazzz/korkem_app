package kz.korkem.invoice.entities;

import jakarta.persistence.*;
import java.time.Instant;
import kz.korkem.invoice.enums.Role;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "app_user")
@Getter
@Setter
@NoArgsConstructor
public class AppUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    @Column(nullable = false)
    private String passwordHash;

    private String firstName;
    private String lastName;
    private String email;
    private String timeZone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role = Role.MANAGER;

    @Column(nullable = false)
    private boolean active = true;

    /** Carried in every JWT; a token with another version is rejected. */
    @Column(nullable = false)
    @Setter(AccessLevel.NONE)
    private int tokenVersion;

    /** The password was set by an admin: the user must replace it before doing anything else. */
    @Column(nullable = false)
    private boolean mustChangePassword;

    private Instant passwordChangedAt;

    /** The authenticator app's key, encrypted (TotpCipher); null when two-step login was never set up. */
    private String totpSecret;

    /** Logins need a code from the app (or a recovery code) after the password. */
    @Column(nullable = false)
    private boolean totpEnabled;

    /** The time step of the last accepted code: the same code cannot be used twice. */
    private Long totpLastStep;

    /** Hashes of the unused recovery codes, one per line. */
    private String totpRecovery;

    /** Two-step login off, its key and recovery codes gone. */
    public void clearTotp() {
        totpSecret = null;
        totpEnabled = false;
        totpLastStep = null;
        totpRecovery = null;
    }

    /** Ends every session of the user: tokens issued before this call stop working. */
    public void revokeTokens() {
        tokenVersion++;
    }
}
