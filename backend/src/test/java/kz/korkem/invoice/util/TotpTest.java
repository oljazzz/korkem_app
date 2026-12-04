package kz.korkem.invoice.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class TotpTest {

    // RFC 6238, appendix B (SHA1): the 8-digit codes there end with these 6 digits
    private static final byte[] KEY = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesTheRfcVectors() {
        assertEquals("287082", Totp.code(KEY, Totp.step(Instant.ofEpochSecond(59))));
        assertEquals("081804", Totp.code(KEY, Totp.step(Instant.ofEpochSecond(1111111109))));
        assertEquals("050471", Totp.code(KEY, Totp.step(Instant.ofEpochSecond(1111111111))));
        assertEquals("005924", Totp.code(KEY, Totp.step(Instant.ofEpochSecond(1234567890))));
    }

    @Test
    void base32RoundTrips() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.base32(KEY));
        assertArrayEquals(KEY, Totp.unbase32("gezd gnbv gy3t qojq gezd gnbv gy3t qojq"));
    }

    @Test
    void acceptsOneStepOfDriftButNeverTheSameCodeTwice() {
        String secret = Totp.base32(KEY);
        Instant now = Instant.ofEpochSecond(1111111111);
        long step = Totp.step(now);
        String previous = Totp.code(KEY, step - 1);
        OptionalLong ok = Totp.verify(secret, previous, now, null);
        assertEquals(step - 1, ok.orElseThrow());
        assertTrue(Totp.verify(secret, previous, now, step - 1).isEmpty());
        assertTrue(Totp.verify(secret, Totp.code(KEY, step - 2), now, null).isEmpty());
        assertTrue(Totp.verify(secret, "12345", now, null).isEmpty());
        assertEquals(step, Totp.verify(secret, Totp.code(KEY, step).substring(0, 3) + " " + Totp.code(KEY, step).substring(3), now, null).orElseThrow());
    }

    @Test
    void uriIsWhatTheAppsRead() {
        assertEquals("otpauth://totp/K%C3%B6rkem:ali%20b?secret=ABC&issuer=K%C3%B6rkem&algorithm=SHA1&digits=6&period=30",
                Totp.uri("Körkem", "ali b", "ABC"));
    }
}
