package com.prism.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Protects /admin/** with a single demo token, sent as {@code X-Admin-Token: <token>} or
 * {@code Authorization: Bearer <token>}. Compared in constant time.
 */
final class AdminTokenInterceptor implements HandlerInterceptor {

    private final byte[] token;

    AdminTokenInterceptor(String token) {
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true; // CORS pre-flight
        }
        String supplied = request.getHeader("X-Admin-Token");
        String auth = request.getHeader("Authorization");
        if (supplied == null && auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            supplied = auth.substring(7).trim();
        }
        if (supplied != null && MessageDigest.isEqual(token, supplied.getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        response.setStatus(401);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":{\"message\":\"Admin token required (X-Admin-Token header).\","
                + "\"type\":\"authentication_error\",\"code\":\"admin_auth_required\"}}");
        return false;
    }
}
