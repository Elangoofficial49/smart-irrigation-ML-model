package com.smartirrigation.handlers;

import java.io.IOException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.smartirrigation.Database;
import com.smartirrigation.SessionManager;
import com.smartirrigation.util.EmailService;
import com.smartirrigation.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.github.cdimascio.dotenv.Dotenv;

public class AuthHandler extends BaseHandler {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9+_.-]+@(.+)$");

    private static final int MAX_SIGNUPS_PER_HOUR = 5;
    private static final int MAX_RESET_REQUESTS_PER_HOUR = 5;
    private static final long ONE_HOUR_MS = 3_600_000L;
    private static final long FIFTEEN_MINUTES_MS = 900_000L;
    private static final Map<String, LongList> signupTracker = new ConcurrentHashMap<>();
    private static final Map<String, LongList> loginFailures = new ConcurrentHashMap<>();
    private static final Map<String, LongList> resetRequests = new ConcurrentHashMap<>();
    private static final Map<String, LongList> otpAttempts = new ConcurrentHashMap<>();

    private static class LongList {
        private final java.util.List<Long> timestamps = new java.util.concurrent.CopyOnWriteArrayList<>();

        public synchronized boolean allow(long now, long windowMs, int max) {
            timestamps.removeIf(t -> now - t > windowMs);
            if (timestamps.size() >= max) {
                return false;
            }
            timestamps.add(now);
            return true;
        }

        public synchronized boolean blocked(long now, long windowMs, int max) {
            timestamps.removeIf(t -> now - t > windowMs);
            return timestamps.size() >= max;
        }

        public synchronized void hit(long now) {
            timestamps.add(now);
        }

        public synchronized void clear() {
            timestamps.clear();
        }
    }

    private static int configuredLimit(String property, int fallback) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static final Dotenv dotenv = Dotenv.configure()
            .directory(System.getProperty("user.dir"))
            .ignoreIfMissing()
            .load();
    private static final String ADMIN_BOOTSTRAP_SECRET = dotenv.get("ADMIN_SECRET_KEY");

    public HttpHandler signup() {
        return this::handleSignup;
    }

    public HttpHandler login() {
        return this::handleLogin;
    }

    public HttpHandler logout() {
        return this::handleLogout;
    }

    public HttpHandler me() {
        return this::handleMe;
    }

    private void handleMe(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String user = currentUser(exchange);
        if (user == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }
        String role = currentUserRole(exchange);
        sendJson(exchange, 200, Json.obj()
                .put("username", user)
                .put("role", role != null ? role : "operator")
                .put("is_admin", isAdmin(exchange))
                .build());
    }

    public HttpHandler forgotPasswordRequest() {
        return this::handleForgotPasswordRequest;
    }

    public HttpHandler forgotPasswordVerify() {
        return this::handleForgotPasswordVerify;
    }

    public HttpHandler forgotPasswordReset() {
        return this::handleForgotPasswordReset;
    }

    private void handleSignup(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            sendJson(exchange, 405, Json.obj().put("error", "Method not allowed").build());
            return;
        }

        // Apply rate limiting on sign up (by IP address)
        String ip = clientIp(exchange);
        LongList tracker = signupTracker.computeIfAbsent(ip, k -> new LongList());
        long now = System.currentTimeMillis();
        if (!tracker.allow(now, ONE_HOUR_MS, MAX_SIGNUPS_PER_HOUR)) {
            sendJson(exchange, 429, Json.obj().put("error", "Too many accounts created from this IP address. Please try again in an hour.").build());
            return;
        }

        Map<String, String> body = Json.parseFlat(readBody(exchange));
        String username = body.getOrDefault("username", "").trim();
        String email = body.getOrDefault("email", "").trim().toLowerCase();
        String password = body.getOrDefault("password", "");
        String adminKey = body.getOrDefault("admin_key", "").trim();

        if (username.isEmpty() || password.isEmpty()) {
            sendJson(exchange, 400, Json.obj().put("error", "Username and password are required").build());
            return;
        }
        if (username.length() < 3 || username.length() > 50) {
            sendJson(exchange, 400, Json.obj().put("error", "Username must be between 3 and 50 characters").build());
            return;
        }
        if (!username.matches("^[A-Za-z0-9_.-]+$")) {
            sendJson(exchange, 400, Json.obj().put("error", "Username can only contain alphanumeric characters, dots, dashes, and underscores").build());
            return;
        }
        // Usernames are case-insensitive identities. Store one canonical form so
        // the existing UNIQUE constraint also closes concurrent signup races.
        username = username.toLowerCase(Locale.ROOT);
        if (email.isEmpty() || !EMAIL_PATTERN.matcher(email).matches() || email.length() > 100) {
            sendJson(exchange, 400, Json.obj().put("error", "A valid email address is required (max 100 chars)").build());
            return;
        }
        String passwordError = Database.passwordPolicyError(password);
        if (passwordError != null) {
            sendJson(exchange, 400, Json.obj().put("error", passwordError).build());
            return;
        }

        String assignedRole = "operator";
        if (ADMIN_BOOTSTRAP_SECRET != null && !ADMIN_BOOTSTRAP_SECRET.isBlank() && ADMIN_BOOTSTRAP_SECRET.equals(adminKey)) {
            assignedRole = "admin";
        }

        try (Connection conn = Database.connect()) {
            // 1. Check if username already exists
            try (PreparedStatement checkUser = conn.prepareStatement("SELECT id FROM users WHERE LOWER(username) = LOWER(?)")) {
                checkUser.setString(1, username);
                try (ResultSet rs = checkUser.executeQuery()) {
                    if (rs.next()) {
                        sendJson(exchange, 409, Json.obj().put("error", "Username is already taken. Please choose another.").build());
                        return;
                    }
                }
            }

            // 2. Check if email already exists
            try (PreparedStatement checkEmail = conn.prepareStatement("SELECT id FROM users WHERE LOWER(email) = LOWER(?)")) {
                checkEmail.setString(1, email);
                try (ResultSet rs = checkEmail.executeQuery()) {
                    if (rs.next()) {
                        sendJson(exchange, 409, Json.obj().put("error", "An account with this email address already exists. Please log in or use Forgot Password.").build());
                        return;
                    }
                }
            }

            String hash = Database.hashPassword(password);

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO users (username, email, password_hash, salt, role) VALUES (?, ?, ?, ?, ?)")) {
                ps.setString(1, username);
                ps.setString(2, email);
                ps.setString(3, hash);
                ps.setString(4, "");
                ps.setString(5, assignedRole);
                ps.executeUpdate();
                logAccess(username, "user", username, "SIGNUP", exchange);
                sendJson(exchange, 201, Json.obj()
                        .put("message", "Account created successfully")
                        .put("role", assignedRole)
                        .build());
            }
        } catch (SQLException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "";
            if ("23505".equals(e.getSQLState()) || msg.toLowerCase(Locale.ROOT).contains("unique")
                    || msg.contains("idx_users_email")) {
                sendJson(exchange, 409, Json.obj().put("error", "Username or email already exists").build());
            } else {
                sendServerError(exchange, e);
            }
        }
    }

    private void handleLogin(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            sendJson(exchange, 405, Json.obj().put("error", "Method not allowed").build());
            return;
        }

        Map<String, String> body = Json.parseFlat(readBody(exchange));
        String identifier = body.getOrDefault("username", "").trim();
        String password = body.getOrDefault("password", "");
        String loginKey = clientIp(exchange) + "|" + identifier.toLowerCase();
        LongList failures = loginFailures.computeIfAbsent(loginKey, k -> new LongList());
        long now = System.currentTimeMillis();
        int maxAttempts = configuredLimit("smartirrigation.maxLoginAttempts", 10);
        if (failures.blocked(now, FIFTEEN_MINUTES_MS, maxAttempts)) {
            sendJson(exchange, 429, Json.obj().put("error", "Too many login attempts. Try again in 15 minutes.").build());
            return;
        }

        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT username, password_hash, salt, role FROM users WHERE LOWER(username) = LOWER(?) OR LOWER(email) = LOWER(?)")) {
            ps.setString(1, identifier);
            ps.setString(2, identifier.toLowerCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    Database.consumePasswordCheckTime(password);
                    failures.hit(now);
                    sendJson(exchange, 401, Json.obj().put("error", "Invalid credentials").build());
                    return;
                }
                String resolvedUsername = rs.getString("username");
                String storedHash = rs.getString("password_hash");
                String salt = rs.getString("salt");
                String role = rs.getString("role");
                if (role == null || role.isBlank()) {
                    role = "operator";
                }

                if (!Database.verifyPassword(password, salt, storedHash)) {
                    failures.hit(now);
                    sendJson(exchange, 401, Json.obj().put("error", "Invalid credentials").build());
                    return;
                }

                if (Database.isLegacyHash(storedHash)) {
                    try (PreparedStatement upgrade = conn.prepareStatement(
                            "UPDATE users SET password_hash = ?, salt = ? WHERE username = ?")) {
                        upgrade.setString(1, Database.hashPassword(password));
                        upgrade.setString(2, "");
                        upgrade.setString(3, resolvedUsername);
                        upgrade.executeUpdate();
                    }
                }

                failures.clear();
                String token = SessionManager.createSession(resolvedUsername, role);
                logAccess(resolvedUsername, "user", resolvedUsername, "LOGIN", exchange);

                sendJson(exchange, 200, Json.obj()
                        .put("message", "Login successful")
                        .put("token", token)
                        .put("username", resolvedUsername)
                        .put("role", role)
                        .build());
            }
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private void handleLogout(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
        String token = SessionManager.extractToken(authHeader);
        SessionManager.invalidate(token);
        sendJson(exchange, 200, Json.obj().put("message", "Logged out").build());
    }

    private void handleForgotPasswordRequest(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            sendJson(exchange, 405, Json.obj().put("error", "Method not allowed").build());
            return;
        }

        System.out.println("[Auth] Password reset request received.");

        Map<String, String> body = Json.parseFlat(readBody(exchange));
        String email = body.getOrDefault("email", "").trim().toLowerCase();

        if (email.isEmpty() || !EMAIL_PATTERN.matcher(email).matches()) {
            sendJson(exchange, 400, Json.obj().put("error", "Please provide a valid email address").build());
            return;
        }

        String resetKey = clientIp(exchange);
        LongList resets = resetRequests.computeIfAbsent(resetKey, k -> new LongList());
        long now = System.currentTimeMillis();
        if (!resets.allow(now, ONE_HOUR_MS, MAX_RESET_REQUESTS_PER_HOUR)) {
            sendJson(exchange, 429, Json.obj().put("error", "Too many reset requests. Try again in an hour.").build());
            return;
        }

        try (Connection conn = Database.connect()) {
            boolean userExists = false;
            boolean emailDeliveryFailed = false;
            try (PreparedStatement ps = conn.prepareStatement("SELECT id FROM users WHERE email = ?")) {
                ps.setString(1, email);
                try (ResultSet rs = ps.executeQuery()) {
                    userExists = rs.next();
                }
            }

            if (userExists) {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE password_resets SET used = TRUE WHERE email = ? AND used = FALSE")) {
                    ps.setString(1, email);
                    ps.executeUpdate();
                }

                int code = 100000 + RANDOM.nextInt(900000);
                String otpCode = String.valueOf(code);
                Instant expiresAt = Instant.now().plus(10, ChronoUnit.MINUTES);

                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO password_resets (email, otp_code, expires_at, used) VALUES (?, ?, ?, FALSE)")) {
                    ps.setString(1, email);
                    ps.setString(2, otpCode);
                    ps.setTimestamp(3, Timestamp.from(expiresAt));
                    ps.executeUpdate();
                }

                EmailService.EmailResult emailResult = EmailService.sendOtpEmail(email, otpCode);
                if (!emailResult.success) {
                    emailDeliveryFailed = true;
                    System.err.println("[Auth] Password reset email was not delivered: " + emailResult.message);
                }
            } else {
                System.out.println("[Auth] Password reset request skipped: no matching account.");
            }

            int responseStatus = emailDeliveryFailed ? 502 : 200;
            String responseMessage = emailDeliveryFailed
                    ? "We couldn't send the verification code right now. Please try again later."
                    : "If an account exists for that address, a verification code may be sent. Check your inbox and spam folder.";
            sendJson(exchange, responseStatus, Json.obj()
                    .put("message", responseMessage)
                    .put("error", responseMessage)
                    .put("email", maskEmail(email))
                    .build());

        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private void handleForgotPasswordVerify(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            sendJson(exchange, 405, Json.obj().put("error", "Method not allowed").build());
            return;
        }

        Map<String, String> body = Json.parseFlat(readBody(exchange));
        String email = body.getOrDefault("email", "").trim().toLowerCase();
        String otp = body.getOrDefault("otp", "").trim();

        if (email.isEmpty() || otp.isEmpty()) {
            sendJson(exchange, 400, Json.obj().put("error", "Email and OTP code are required").build());
            return;
        }
        if (otpAttemptBlocked(email)) {
            sendJson(exchange, 429, Json.obj().put("error", "Too many verification attempts. Try again in 15 minutes.").build());
            return;
        }

        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT id FROM password_resets WHERE email = ? AND otp_code = ? AND used = FALSE AND expires_at > ? ORDER BY id DESC LIMIT 1")) {
            ps.setString(1, email);
            ps.setString(2, otp);
            ps.setTimestamp(3, Timestamp.from(Instant.now()));

            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    recordOtpFailure(email);
                    sendJson(exchange, 400, Json.obj().put("error", "Invalid or expired OTP verification code").build());
                    return;
                }
                sendJson(exchange, 200, Json.obj()
                        .put("message", "OTP verified successfully")
                        .put("valid", true)
                        .build());
            }
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private void handleForgotPasswordReset(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            sendJson(exchange, 405, Json.obj().put("error", "Method not allowed").build());
            return;
        }

        Map<String, String> body = Json.parseFlat(readBody(exchange));
        String email = body.getOrDefault("email", "").trim().toLowerCase();
        String otp = body.getOrDefault("otp", "").trim();
        String newPassword = body.getOrDefault("new_password", "");

        if (email.isEmpty() || otp.isEmpty() || newPassword.isEmpty()) {
            sendJson(exchange, 400, Json.obj().put("error", "Email, OTP, and new password are required").build());
            return;
        }
        String passwordError = Database.passwordPolicyError(newPassword);
        if (passwordError != null) {
            sendJson(exchange, 400, Json.obj().put("error", passwordError).build());
            return;
        }
        if (otpAttemptBlocked(email)) {
            sendJson(exchange, 429, Json.obj().put("error", "Too many verification attempts. Try again in 15 minutes.").build());
            return;
        }

        try (Connection conn = Database.connect()) {
            int resetId;
            // 1. Verify OTP
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id FROM password_resets WHERE email = ? AND otp_code = ? AND used = FALSE AND expires_at > ? ORDER BY id DESC LIMIT 1")) {
                ps.setString(1, email);
                ps.setString(2, otp);
                ps.setTimestamp(3, Timestamp.from(Instant.now()));
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        recordOtpFailure(email);
                        sendJson(exchange, 400, Json.obj().put("error", "Invalid or expired OTP verification code").build());
                        return;
                    }
                    resetId = rs.getInt("id");
                }
            }

            String hash = Database.hashPassword(newPassword);

            String username = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE users SET password_hash = ?, salt = ? WHERE email = ?")) {
                ps.setString(1, hash);
                ps.setString(2, "");
                ps.setString(3, email);
                int updated = ps.executeUpdate();
                if (updated == 0) {
                    sendJson(exchange, 404, Json.obj().put("error", "User account not found").build());
                    return;
                }
            }

            if (resetId != -1) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE password_resets SET used = TRUE WHERE id = ?")) {
                    ps.setInt(1, resetId);
                    ps.executeUpdate();
                }
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT username FROM users WHERE email = ?")) {
                ps.setString(1, email);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) username = rs.getString("username");
                }
            }
            SessionManager.invalidateUser(username);

            sendJson(exchange, 200, Json.obj()
                    .put("message", "Password has been successfully updated. You can now log in.")
                    .build());

        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private boolean otpAttemptBlocked(String email) {
        LongList attempts = otpAttempts.computeIfAbsent(email, k -> new LongList());
        int max = configuredLimit("smartirrigation.maxOtpAttempts", 8);
        return attempts.blocked(System.currentTimeMillis(), FIFTEEN_MINUTES_MS, max);
    }

    private void recordOtpFailure(String email) {
        otpAttempts.computeIfAbsent(email, k -> new LongList()).hit(System.currentTimeMillis());
    }

    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 2) return email;
        String name = email.substring(0, at);
        String domain = email.substring(at);
        return name.charAt(0) + "***" + name.charAt(name.length() - 1) + domain;
    }
}
