package kz.korkem.invoice.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import kz.korkem.invoice.exception.PayloadTooLargeException;
import kz.korkem.invoice.properties.Messages;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class BodySizeFilterTest {

    private final StaticMessageSource texts = new StaticMessageSource();

    private BodySizeFilter filter() {
        texts.setUseCodeAsDefaultMessage(true);
        return new BodySizeFilter(new Messages(texts));
    }

    private MockFilterChain send(String uri, int size, boolean chunked, MockHttpServletResponse res) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", uri) {
            @Override public long getContentLengthLong() { return chunked ? -1 : super.getContentLengthLong(); }
        };
        req.setContent(new byte[size]);
        MockFilterChain chain = new MockFilterChain();
        filter().doFilter(req, res, chain);
        return chain;
    }

    private int status(String uri, int size) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = send(uri, size, false, res);
        if (res.getStatus() == 413) assertNull(chain.getRequest(), "refused unread");
        return res.getStatus();
    }

    @Test
    void refusesBodiesOverTheLimit() throws Exception {
        assertEquals(200, status("/api/auth/login", BodySizeFilter.AUTH_LIMIT));
        assertEquals(413, status("/api/auth/login", BodySizeFilter.AUTH_LIMIT + 1));
        assertEquals(413, status("/%61pi/%61uth/login", BodySizeFilter.AUTH_LIMIT + 1));
        assertEquals(200, status("/api/invoices", BodySizeFilter.LIMIT));
        assertEquals(413, status("/api/invoices", BodySizeFilter.LIMIT + 1));
        assertEquals(413, status("/anything", BodySizeFilter.LIMIT + 1));
    }

    @Test
    void cutsOffBodiesOfUndeclaredLength() throws Exception {
        var ok = send("/api/auth/login", BodySizeFilter.AUTH_LIMIT, true, new MockHttpServletResponse()).getRequest();
        assertEquals(BodySizeFilter.AUTH_LIMIT, ok.getInputStream().readAllBytes().length);
        var stream = send("/api/auth/login", BodySizeFilter.AUTH_LIMIT + 1, true, new MockHttpServletResponse()).getRequest();
        assertThrows(PayloadTooLargeException.class, () -> stream.getInputStream().readAllBytes());
        var reader = send("/api/auth/login", BodySizeFilter.AUTH_LIMIT + 1, true, new MockHttpServletResponse()).getRequest();
        assertThrows(PayloadTooLargeException.class, () -> reader.getReader().lines().count());
        var single = send("/api/auth/login", BodySizeFilter.AUTH_LIMIT + 1, true, new MockHttpServletResponse()).getRequest().getInputStream();
        assertThrows(PayloadTooLargeException.class, () -> { while (single.read() >= 0) { } });
    }
}
