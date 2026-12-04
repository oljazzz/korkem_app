package kz.korkem.invoice.exception;

import org.springframework.http.HttpStatus;

/**
 * 401 after a right password: the login needs a two-step code ({@code error.totp.required}) or the one
 * given was wrong ({@code error.totp.wrong}). The response marks the "totp" field so the form asks for it.
 */
public class TwoFactorRequiredException extends ApiException {

    public TwoFactorRequiredException(String key) {
        super(HttpStatus.UNAUTHORIZED, key);
    }
}
