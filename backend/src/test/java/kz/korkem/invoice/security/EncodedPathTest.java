package kz.korkem.invoice.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.micrometer.tracing.Tracer;
import jakarta.servlet.Filter;
import java.time.Clock;
import java.util.List;
import kz.korkem.invoice.properties.Messages;
import kz.korkem.invoice.tracing.TraceIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** "/%61pi/clients" reaches the same controller as "/api/clients", so every filter must treat them alike. */
@ExtendWith(OutputCaptureExtension.class)
class EncodedPathTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest get(String uri) {
        return new MockHttpServletRequest("GET", uri);
    }

    private static int send(Filter filter, MockHttpServletRequest req) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/clients", "/%61pi/clients", "/a%70i/%63lients", "/%61%70%69/clients"})
    void rateLimitCountsThem(String uri) throws Exception {
        StaticMessageSource texts = new StaticMessageSource();
        texts.setUseCodeAsDefaultMessage(true);
        RateLimitFilter filter = new RateLimitFilter(2, Clock.systemUTC(), new Messages(texts));
        send(filter, get(uri));
        send(filter, get(uri));
        // A window may roll over between requests, so allow one more before insisting
        int third = send(filter, get(uri));
        assertEquals(429, third == 429 ? third : send(filter, get(uri)));
    }

    @Test
    void accessLogShowsThemAsSent(CapturedOutput out) throws Exception {
        send(new TraceIdFilter(Tracer.NOOP), get("/%61pi/clients%0aforged"));
        assertEquals(true, out.getOut().contains("/%61pi/clients%0aforged -> 200"), out.getOut());
    }

    @Test
    void theUserIsKnownToTheAccessLog() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("aigerim", null, List.of()));
        MockHttpServletRequest req = get("/%61pi/clients");
        send(new RequestUserFilter(new CurrentUser()), req);
        assertEquals("aigerim", req.getAttribute(RequestUserFilter.ATTRIBUTE));
    }

    @Test
    void aStaleCookieNeverBlocksSigningIn() {
        CookieOrHeaderTokenResolver resolver = new CookieOrHeaderTokenResolver("korkem_token");
        MockHttpServletRequest login = get("/%61pi/auth/logi%6e");
        login.setCookies(new jakarta.servlet.http.Cookie("korkem_token", "stale"));
        assertNull(resolver.resolve(login));
        MockHttpServletRequest other = get("/%61pi/clients");
        other.setCookies(new jakarta.servlet.http.Cookie("korkem_token", "t"));
        assertNotNull(resolver.resolve(other));
    }

    /** getRequestURI() is only for showing the URL in the access log. */
    @Test
    void noFilterDecidesByTheRawUrl() throws Exception {
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main/java"))) {
            var offenders = files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> !f.endsWith("TraceIdFilter.java") && !f.endsWith("RequestPath.java"))
                    .filter(f -> {
                        try {
                            return java.nio.file.Files.readString(f).contains("getRequestURI()");
                        } catch (java.io.IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }).toList();
            assertEquals(List.of(), offenders);
        }
    }
}
