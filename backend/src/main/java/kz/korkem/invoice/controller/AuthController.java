package kz.korkem.invoice.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import kz.korkem.invoice.dto.UserDtos.LoginRequest;
import kz.korkem.invoice.dto.UserDtos.LoginResponse;
import kz.korkem.invoice.dto.UserDtos.PasswordChangeRequest;
import kz.korkem.invoice.dto.UserDtos.RecoveryCodes;
import kz.korkem.invoice.dto.UserDtos.TotpCode;
import kz.korkem.invoice.dto.UserDtos.TotpOff;
import kz.korkem.invoice.dto.UserDtos.TotpSetup;
import kz.korkem.invoice.dto.UserDtos.UserDto;
import kz.korkem.invoice.security.SessionCookie;
import kz.korkem.invoice.service.AuthService;
import kz.korkem.invoice.service.TokenService;
import kz.korkem.invoice.service.TwoFactorService;
import kz.korkem.invoice.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

/** Sign-in and sign-out, and a user's own password. The session token travels in {@link SessionCookie}. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService auth;
    private final UserService users;
    private final SessionCookie cookie;
    private final TwoFactorService twoFactor;

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        return started(auth.login(req.username(), req.password(), req.code(), Boolean.TRUE.equals(req.remember()), http.getRemoteAddr()));
    }

    /** Ends this session: its tokens stop working at once, copies included. Other devices stay signed in. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http) {
        auth.logout(cookie.token(http));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.clear()).build();
    }

    /** Ends every session of the current user, on all devices. */
    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(Principal principal) {
        auth.signOutEverywhere(principal.getName());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.clear()).build();
    }

    /** Changes the current user's password; other sessions end, this one continues with a new token. */
    @PostMapping("/password")
    public ResponseEntity<LoginResponse> changePassword(@Valid @RequestBody PasswordChangeRequest req,
                                                        JwtAuthenticationToken principal, HttpServletRequest http) {
        boolean remember = Boolean.TRUE.equals(principal.getToken().getClaimAsBoolean(TokenService.REMEMBER));
        return started(auth.changePassword(principal.getName(), req.currentPassword(), req.newPassword(), remember,
                http.getRemoteAddr()));
    }

    /** A new key for the user's authenticator app; two-step login is on only after {@link #enableTotp}. */
    @PostMapping("/2fa/setup")
    public ResponseEntity<TotpSetup> setupTotp(Principal principal) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(twoFactor.setup(principal.getName()));
    }

    /** Turns two-step login on with a first code from the app; the recovery codes are shown only now. */
    @PostMapping("/2fa/enable")
    public ResponseEntity<RecoveryCodes> enableTotp(@Valid @RequestBody TotpCode req, Principal principal) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(twoFactor.enable(principal.getName(), req.code()));
    }

    @PostMapping("/2fa/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableTotp(@Valid @RequestBody TotpOff req, Principal principal) {
        twoFactor.disable(principal.getName(), req.password(), req.code());
    }

    @GetMapping("/me")
    public UserDto me(Principal principal) {
        return users.byUsername(principal.getName());
    }

    private ResponseEntity<LoginResponse> started(AuthService.Login login) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.set(login.session()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new LoginResponse(login.session().expiresAt(), login.user()));
    }
}
