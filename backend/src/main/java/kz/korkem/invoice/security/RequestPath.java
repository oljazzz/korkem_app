package kz.korkem.invoice.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UrlPathHelper;

/**
 * The path controllers are matched by: decoded, so "/%61pi/clients" is "/api/clients". Filters decide by
 * this and never by {@code getRequestURI()}, which is the URL as it was typed: deciding by that let a
 * differently written URL slip past a filter and still reach the controller.
 */
public final class RequestPath {

    private static final UrlPathHelper HELPER = new UrlPathHelper();

    private RequestPath() {}

    public static String of(HttpServletRequest request) {
        return HELPER.getPathWithinApplication(request);
    }

    public static boolean isApi(HttpServletRequest request) {
        return of(request).startsWith("/api/");
    }
}
