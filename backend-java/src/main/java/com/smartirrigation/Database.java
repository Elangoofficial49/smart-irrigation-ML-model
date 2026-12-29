package com.smartirrigation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.net.URI;
import java.net.URLDecoder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;

import at.favre.lib.crypto.bcrypt.BCrypt;
import io.github.cdimascio.dotenv.Dotenv;

/**
 * Robust Database layer supporting PostgreSQL (Supabase) with seamless
 * embedded fallback (H2 in PostgreSQL-compatibility mode) for 100% offline & paused-cloud resilience.
 */
public class Database {

    private static final Dotenv dotenv = Dotenv.configure()
            .directory(System.getProperty("user.dir"))
            .ignoreIfMissing()
            .load();

    private static final String REMOTE_URL = jdbcUrl(configValueStatic("DB_URL"));
    private static final String REMOTE_USER = remoteUser();
    private static final String REMOTE_PASSWORD = remotePassword();
    private static final boolean REQUIRE_REMOTE_DB = Boolean.parseBoolean(
            System.getenv().getOrDefault("REQUIRE_REMOTE_DB", "false"));

    private static final String LOCAL_URL = "jdbc:h2:./smart_irrigation_local;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE";
    private static final String LOCAL_USER = "sa";
    private static final String LOCAL_PASSWORD = "";

    private static boolean useLocalFallback = false;

    static {
        System.out.println("[Database] Remote DB_URL configured: " + (REMOTE_URL != null && !REMOTE_URL.isBlank() ? "yes" : "no"));

        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException ignored) {}

        try {
            Class.forName("org.h2.Driver");
        } catch (ClassNotFoundException ignored) {}
    }

    public static Connection getConnection() throws SQLException {
        if (forceLocalDb() || useLocalFallback) {
            useLocalFallback = true;
            return DriverManager.getConnection(localUrl(), LOCAL_USER, LOCAL_PASSWORD);
        }
        try {
            if (REMOTE_URL == null || REMOTE_URL.isBlank()) {
                throw new SQLException("No remote DB_URL configured in .env");
            }
            return DriverManager.getConnection(REMOTE_URL, REMOTE_USER, REMOTE_PASSWORD);
        } catch (SQLException e) {
            if (REQUIRE_REMOTE_DB) {
                throw new SQLException("Required remote database is unavailable", e);
            }
            System.err.println("[Database] Remote database unreachable. Falling back to local embedded database.");
            useLocalFallback = true;
            return DriverManager.getConnection(localUrl(), LOCAL_USER, LOCAL_PASSWORD);
        }
    } 

    private static String configValueStatic(String name) {
        String env = System.getenv(name);
        if (env != null && !env.isBlank()) return env.trim();
        String fileValue = dotenv.get(name);
        return fileValue == null || fileValue.isBlank() ? null : fileValue.trim();
    }

    private static String jdbcUrl(String url) {
        if (url == null || url.isBlank()) return null;
        if (url.startsWith("jdbc:")) return url;
        if (url.startsWith("postgres://") || url.startsWith("postgresql://")) {
            int schemeSeparator = url.indexOf("://");
            String remainder = url.substring(schemeSeparator + 3);
            int userInfoEnd = remainder.indexOf('@');
            if (userInfoEnd >= 0) remainder = remainder.substring(userInfoEnd + 1);
            return "jdbc:postgresql://" + remainder;
        }
        return url;
    }

    private static String remoteUser() {
        String configured = configValueStatic("DB_USER");
        if (configured != null) return configured;
        return uriUserInfoValue(configValueStatic("DB_URL"), true);
    }

    private static String remotePassword() {
        String configured = configValueStatic("DB_PASSWORD");
        if (configured != null) return configured;
        return uriUserInfoValue(configValueStatic("DB_URL"), false);
    }

    private static String uriUserInfoValue(String url, boolean user) {
        if (url == null || url.isBlank()) return null;
        try {
            String uriValue = url;
            if (uriValue.startsWith("jdbc:")) uriValue = uriValue.substring("jdbc:".length());
            URI uri = URI.create(uriValue);
            String info = uri.getRawUserInfo();
            if (info == null) return null;
            int separator = info.indexOf(':');
            String value = user
                    ? (separator >= 0 ? info.substring(0, separator) : info)
                    : (separator >= 0 ? info.substring(separator + 1) : null);
            return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Tests and CI set this so model startup never opens the configured remote database. */
    private static boolean forceLocalDb() {
        return Boolean.parseBoolean(System.getProperty("smartirrigation.forceLocalDb", "false"))
                || Boolean.parseBoolean(System.getenv().getOrDefault("FORCE_LOCAL_DB", "false"));
    }

    private static String localUrl() {
        String override = System.getProperty("smartirrigation.localDbUrl");
        if (override != null && !override.isBlank()) return override.trim();
        String env = System.getenv("LOCAL_DB_URL");
        if (env != null && !env.isBlank()) return env.trim();
        return LOCAL_URL;
    }

    public static Connection connect() throws SQLException {
        return getConnection();
    }

    public static void init() {
        try (Connection conn = connect(); Statement st = conn.createStatement()) {

            st.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id SERIAL PRIMARY KEY,
                    username VARCHAR(255) UNIQUE NOT NULL,
                    email VARCHAR(255) UNIQUE,
                    password_hash VARCHAR(255) NOT NULL,
                    salt VARCHAR(255) NOT NULL,
                    role VARCHAR(50) DEFAULT 'operator',
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            try {
                st.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS email VARCHAR(255);");
                st.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(50) DEFAULT 'operator';");
                st.execute("DELETE FROM users a USING users b WHERE a.id < b.id AND a.email IS NOT NULL AND LOWER(a.email) = LOWER(b.email);");
                st.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email_unique ON users (LOWER(email));");
            } catch (SQLException ignored) {
            }

            st.execute("""
                CREATE TABLE IF NOT EXISTS access_audit_logs (
                    id SERIAL PRIMARY KEY,
                    username VARCHAR(255) NOT NULL,
                    entity_type VARCHAR(100) NOT NULL,
                    entity_id VARCHAR(100) NOT NULL,
                    action VARCHAR(50) NOT NULL,
                    ip_address VARCHAR(100),
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS password_resets (
                    id SERIAL PRIMARY KEY,
                    email VARCHAR(255) NOT NULL,
                    otp_code VARCHAR(10) NOT NULL,
                    expires_at TIMESTAMP NOT NULL,
                    used BOOLEAN DEFAULT FALSE,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS sensors (
                    id SERIAL PRIMARY KEY,
                    username VARCHAR(255),
                    soil_moisture DOUBLE PRECISION NOT NULL,
                    temperature DOUBLE PRECISION NOT NULL,
                    humidity DOUBLE PRECISION NOT NULL,
                    rainfall_prob DOUBLE PRECISION NOT NULL,
                    recorded_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);
            try {
                st.execute("ALTER TABLE sensors ADD COLUMN IF NOT EXISTS username VARCHAR(255)");
            } catch (SQLException ignored) {
            }

            st.execute("""
                CREATE TABLE IF NOT EXISTS sessions (
                    token VARCHAR(80) PRIMARY KEY,
                    username VARCHAR(255) NOT NULL,
                    role VARCHAR(50) NOT NULL,
                    expires_at BIGINT NOT NULL
                )
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS crops (
                    id SERIAL PRIMARY KEY,
                    user_id INT,
                    username VARCHAR(255),
                    crop_name VARCHAR(255) NOT NULL,
                    variety VARCHAR(255),
                    field_plot VARCHAR(100),
                    area_acres DOUBLE PRECISION,
                    planting_date VARCHAR(50),
                    growth_stage VARCHAR(100),
                    irrigation_status VARCHAR(100),
                    notes TEXT,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            for (String column : new String[]{
                    "user_id INT",
                    "username VARCHAR(255)",
                    "variety VARCHAR(255)",
                    "field_plot VARCHAR(100)",
                    "growth_stage VARCHAR(100)",
                    "irrigation_status VARCHAR(100)"}) {
                try {
                    st.execute("ALTER TABLE crops ADD COLUMN IF NOT EXISTS " + column);
                } catch (SQLException ignored) {
                }
            }
            try {
                st.execute("UPDATE crops SET field_plot = 'Plot A-1' WHERE field_plot IS NULL OR field_plot = ''");
                st.execute("UPDATE crops SET variety = 'Standard Cultivar' WHERE variety IS NULL OR variety = ''");
            } catch (SQLException ignored) {
            }

            st.execute("""
                CREATE TABLE IF NOT EXISTS irrigation_logs (
                    id SERIAL PRIMARY KEY,
                    status VARCHAR(50) NOT NULL,
                    mode VARCHAR(50) NOT NULL,
                    triggered_by VARCHAR(255),
                    confidence DOUBLE PRECISION,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            // Record the sensor inputs and model behind each decision, so logged
            // decisions can later be used as real training data.
            for (String column : new String[]{
                    "soil_moisture DOUBLE PRECISION",
                    "temperature DOUBLE PRECISION",
                    "humidity DOUBLE PRECISION",
                    "rainfall_prob DOUBLE PRECISION",
                    "model_name VARCHAR(100)"}) {
                try {
                    st.execute("ALTER TABLE irrigation_logs ADD COLUMN IF NOT EXISTS " + column);
                } catch (SQLException e) {
                    System.err.println("[Database] Could not add irrigation_logs column (" + column + "): " + e.getMessage());
                }
            }

            st.execute("""
                CREATE TABLE IF NOT EXISTS vector_patterns (
                    id SERIAL PRIMARY KEY,
                    archetype VARCHAR(64) NOT NULL,
                    vector_data TEXT NOT NULL,
                    label INT NOT NULL,
                    confidence DOUBLE PRECISION,
                    description TEXT,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                );
            """);

            // Seed default admin and sensor simulation if empty
            seedDefaultsIfEmpty(conn);

            System.out.println("[Database] Database initialized successfully (" + (useLocalFallback ? "Local Embedded H2" : "Remote PostgreSQL") + ")");
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize database", e);
        }
    }

    /**
     * Creates the first admin only when the users table is empty and
     * ADMIN_USERNAME, ADMIN_EMAIL, and ADMIN_PASSWORD are all set.
     * Demo crops and one sensor reading belong to that admin.
     */
    private static void seedDefaultsIfEmpty(Connection conn) {
        try {
            String username = configValue("ADMIN_USERNAME", "smartirrigation.adminUsername");
            String email = configValue("ADMIN_EMAIL", "smartirrigation.adminEmail");
            String password = configValue("ADMIN_PASSWORD", "smartirrigation.adminPassword");
            if (username == null || email == null || password == null) {
                System.out.println("[Database] Admin bootstrap not configured. No default user was created.");
                return;
            }
            if (passwordPolicyError(password) != null) {
                System.err.println("[Database] Admin bootstrap skipped: ADMIN_PASSWORD must be at least 8 characters and include a number and a symbol.");
                return;
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM users");
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getInt(1) > 0) return;
            }

            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT INTO users (username, email, password_hash, salt, role) VALUES (?, ?, ?, ?, ?)")) {
                ins.setString(1, username);
                ins.setString(2, email.toLowerCase());
                ins.setString(3, hashPassword(password));
                ins.setString(4, "");
                ins.setString(5, "admin");
                ins.executeUpdate();
            }

            try (PreparedStatement sensor = conn.prepareStatement(
                    "INSERT INTO sensors (username, soil_moisture, temperature, humidity, rainfall_prob) VALUES (?, 48.5, 30.2, 55.0, 15.0)")) {
                sensor.setString(1, username);
                sensor.executeUpdate();
            }

            try (PreparedStatement crop = conn.prepareStatement(
                    "INSERT INTO crops (user_id, username, crop_name, variety, field_plot, area_acres, planting_date, growth_stage, irrigation_status, notes) "
                            + "VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                insertDemoCrop(crop, username, "Sugarcane", "Co 86032", "Plot A-1 (North)", 5.0, "2026-06-15", "Vegetative", "Optimal", "Precision subsurface drip line installed");
                insertDemoCrop(crop, username, "Rice / Paddy", "ADT 43", "Plot B-2 (East)", 3.5, "2026-08-10", "Tillering", "Requires Irrigation", "AWD alternate wetting and drying regime");
                insertDemoCrop(crop, username, "Cotton", "MCU 5", "Plot C-1 (West)", 4.0, "2026-07-22", "Flowering", "Optimal", "Deep root zone moisture probe #3");
            }
            System.out.println("[Database] Bootstrapped admin account '" + username + "'.");
        } catch (SQLException e) {
            System.err.println("[Database] Admin bootstrap skipped: " + e.getMessage());
        }
    }

    private static void insertDemoCrop(PreparedStatement crop, String username, String name, String variety,
                                       String plot, double acres, String planted, String stage, String irrigation, String notes) throws SQLException {
        crop.setString(1, username);
        crop.setString(2, name);
        crop.setString(3, variety);
        crop.setString(4, plot);
        crop.setDouble(5, acres);
        crop.setString(6, planted);
        crop.setString(7, stage);
        crop.setString(8, irrigation);
        crop.setString(9, notes);
        crop.executeUpdate();
    }

    private static String configValue(String envName, String propertyName) {
        String property = System.getProperty(propertyName);
        if (property != null && !property.isBlank()) return property.trim();
        String env = System.getenv(envName);
        if (env != null && !env.isBlank()) return env.trim();
        String fromFile = dotenv.get(envName);
        if (fromFile != null && !fromFile.isBlank()) return fromFile.trim();
        return null;
    }

    /** @return null when the password is acceptable */
    public static String passwordPolicyError(String password) {
        if (password == null || password.length() < 8) {
            return "Password must be at least 8 characters and include a number and a symbol";
        }
        if (password.length() > 128) {
            return "Password is too long (maximum 128 characters)";
        }
        boolean number = false;
        boolean symbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c >= '0' && c <= '9') number = true;
            else if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) symbol = true;
        }
        if (!number || !symbol) {
            return "Password must be at least 8 characters and include a number and a symbol";
        }
        return null;
    }

    // ---------- Password hashing (bcrypt, with verify-and-upgrade for old SHA-256 hashes) ----------

    public static String randomSalt() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt);
    }

    private static final String LOGIN_PADDING_HASH =
            BCrypt.withDefaults().hashToString(12, "padding-not-a-user".toCharArray());

    public static String hashPassword(String password) {
        return BCrypt.withDefaults().hashToString(12, password.toCharArray());
    }

    /** Runs a bcrypt compare so a missing account takes about as long as a real one. */
    public static void consumePasswordCheckTime(String password) {
        String attempt = password == null ? "" : password;
        BCrypt.verifyer().verify(attempt.toCharArray(), LOGIN_PADDING_HASH);
    }

    public static boolean isLegacyHash(String expectedHash) {
        return expectedHash == null || !expectedHash.startsWith("$2");
    }

    /** Old accounts used one round of SHA-256 over a random salt. */
    public static String legacyHash(String password, String salt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(Base64.getDecoder().decode(salt));
            byte[] hashed = md.digest(password.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not supported", e);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    public static boolean verifyPassword(String password, String salt, String expectedHash) {
        if (expectedHash == null || password == null) return false;
        if (!isLegacyHash(expectedHash)) {
            return BCrypt.verifyer().verify(password.toCharArray(), expectedHash).verified;
        }
        if (salt == null || salt.isBlank()) return false;
        String actual = legacyHash(password, salt);
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8));
    }
}
