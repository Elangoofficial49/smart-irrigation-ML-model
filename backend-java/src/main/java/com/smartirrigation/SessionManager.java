package com.smartirrigation;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;

/**
 * Login sessions stored in the database so every backend process sees the same tokens.
 * A session lasts 24 hours from creation and is rejected after that.
 */
public class SessionManager {

    public static final long SESSION_TTL_MS = 24L * 60 * 60 * 1000;

    public static class UserSession {
        public final String username;
        public final String role;

        public UserSession(String username, String role) {
            this.username = username;
            this.role = (role != null && !role.isBlank()) ? role : "operator";
        }
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    public static String createSession(String username) {
        return createSession(username, "operator");
    }

    public static String createSession(String username, String role) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String assignedRole = (role != null && !role.isBlank()) ? role : "operator";
        long expiresAt = System.currentTimeMillis() + SESSION_TTL_MS;
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO sessions (token, username, role, expires_at) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, token);
            ps.setString(2, username);
            ps.setString(3, assignedRole);
            ps.setLong(4, expiresAt);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Could not create session", e);
        }
        purgeExpired();
        return token;
    }

    public static UserSession sessionForToken(String token) {
        if (token == null || token.isBlank()) return null;
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT username, role, expires_at FROM sessions WHERE token = ?")) {
            ps.setString(1, token);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                if (rs.getLong("expires_at") < System.currentTimeMillis()) {
                    invalidate(token);
                    return null;
                }
                return new UserSession(rs.getString("username"), rs.getString("role"));
            }
        } catch (SQLException e) {
            System.err.println("[Session] Lookup failed");
            return null;
        }
    }

    public static String usernameForToken(String token) {
        UserSession s = sessionForToken(token);
        return s != null ? s.username : null;
    }

    public static String roleForToken(String token) {
        UserSession s = sessionForToken(token);
        return s != null ? s.role : null;
    }

    public static void invalidate(String token) {
        if (token == null || token.isBlank()) return;
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM sessions WHERE token = ?")) {
            ps.setString(1, token);
            ps.executeUpdate();
        } catch (SQLException e) {
            System.err.println("[Session] Could not invalidate token");
        }
    }

    public static void invalidateUser(String username) {
        if (username == null || username.isBlank()) return;
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM sessions WHERE username = ?")) {
            ps.setString(1, username);
            ps.executeUpdate();
        } catch (SQLException e) {
            System.err.println("[Session] Could not invalidate user sessions");
        }
    }

    private static void purgeExpired() {
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM sessions WHERE expires_at < ?")) {
            ps.setLong(1, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    public static String extractToken(String authorizationHeader) {
        if (authorizationHeader == null) return null;
        if (authorizationHeader.startsWith("Bearer ")) {
            return authorizationHeader.substring("Bearer ".length()).trim();
        }
        return authorizationHeader.trim();
    }
}
