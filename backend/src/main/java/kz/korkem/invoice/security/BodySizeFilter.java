package kz.korkem.invoice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import kz.korkem.invoice.exception.PayloadTooLargeException;
import kz.korkem.invoice.properties.Messages;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bounds how much of a request body is ever read: the JSON parser holds a whole value in memory, so a few
 * huge bodies sent at once could exhaust the heap and stop the server, even from someone not signed in.
 * A declared length over the limit is refused unread; a body without one (chunked) is cut off while it is
 * read. Applies to every path: only the limit depends on it, and it is taken from the decoded path, the
 * one the controllers are matched by, so writing the URL differently does not get around it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 30)
public class BodySizeFilter extends OncePerRequestFilter {

    /** /api/auth/**: a login and a couple of passwords. The only bodies read before authentication. */
    static final int AUTH_LIMIT = 10_000;
    /** Far above the largest real invoice. */
    static final int LIMIT = 1_000_000;

    private final String body;

    public BodySizeFilter(Messages messages) {
        this.body = JsonMapper.builder().build().writeValueAsString(Map.of("message", messages.get("error.payloadTooLarge")));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        int limit = RequestPath.of(request).startsWith("/api/auth/") ? AUTH_LIMIT : LIMIT;
        if (request.getContentLengthLong() > limit) {
            response.setStatus(413);
            response.setHeader("Connection", "close");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(body);
            return;
        }
        chain.doFilter(new LimitedRequest(request, limit), response);
    }

    private static final class LimitedRequest extends HttpServletRequestWrapper {

        private final int limit;
        private ServletInputStream stream;

        LimitedRequest(HttpServletRequest request, int limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) stream = new LimitedStream(super.getInputStream(), limit);
            return stream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    encoding == null ? StandardCharsets.UTF_8.name() : encoding));
        }
    }

    private static final class LimitedStream extends ServletInputStream {

        private final ServletInputStream in;
        private long left;

        LimitedStream(ServletInputStream in, int limit) {
            this.in = in;
            this.left = limit;
        }

        private int counted(int n) {
            if (n > 0 && (left -= n) < 0) throw new PayloadTooLargeException();
            return n;
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) counted(1);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return counted(in.read(b, off, len));
        }

        @Override
        public boolean isFinished() {
            return in.isFinished();
        }

        @Override
        public boolean isReady() {
            return in.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            in.setReadListener(listener);
        }
    }
}
