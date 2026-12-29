package com.smartirrigation.util;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import io.github.cdimascio.dotenv.Dotenv;

/**
 * Sends password-reset emails through the Brevo transactional email API.
 */
public class EmailService {
    private static final URI BREVO_API_URI = URI.create("https://api.brevo.com/v3/smtp/email");
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    public static class EmailResult {
        public final boolean success;
        public final boolean isDevMode;
        public final String message;

        public EmailResult(boolean success, boolean isDevMode, String message) {
            this.success = success;
            this.isDevMode = isDevMode;
            this.message = message;
        }
    }

    /**
     * Attempts to send a 6-digit OTP verification email to the user's registered email address.
     * Reads deployment environment variables first, then local .env values.
     */
    public static EmailResult sendOtpEmail(String recipientEmail, String otpCode) {
        Dotenv dotenv = loadDotenv(Path.of(System.getProperty("user.dir")));

        String apiKey = configValue("BREVO_API_KEY", null, dotenv);
        String senderEmail = configValue("BREVO_SENDER_EMAIL",
                configValue("SMTP_FROM", null, dotenv), dotenv);
        String senderName = configValue("BREVO_SENDER_NAME", "AgroPulse", dotenv);
        senderEmail = extractEmailAddress(senderEmail);

        if (apiKey == null || apiKey.isBlank() || senderEmail == null || senderEmail.isBlank()) {
            System.err.println("[Email] Brevo API key or sender email is not configured. Password reset email was not sent.");
            return new EmailResult(false, true, "Brevo email configuration is incomplete");
        }

        return sendOtpEmail(HTTP_CLIENT, BREVO_API_URI, apiKey, senderEmail, senderName, recipientEmail, otpCode);
    }

    static EmailResult sendOtpEmail(
            HttpClient httpClient,
            URI endpoint,
            String apiKey,
            String senderEmail,
            String senderName,
            String recipientEmail,
            String otpCode) {
        String sender = Json.obj()
                .put("name", senderName)
                .put("email", senderEmail)
                .build();
        String recipient = Json.obj()
                .put("email", recipientEmail)
                .build();
        String payload = Json.obj()
                .putRaw("sender", sender)
                .putRaw("to", "[" + recipient + "]")
                .put("subject", "Your Password Reset Code - AgroPulse")
                .put("htmlContent", buildOtpHtmlEmail(otpCode))
                .build();

        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(REQUEST_TIMEOUT)
                .header("api-key", apiKey)
                .header("accept", "application/json")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                System.out.println("[EmailService] Brevo accepted the password reset email request.");
                return new EmailResult(true, false, "Brevo accepted the email request");
            }

            System.err.println("[EmailService] Brevo API returned HTTP " + response.statusCode()
                    + ": " + safeProviderError(response.body()));
            return new EmailResult(false, false, "Brevo API request failed (HTTP " + response.statusCode() + ")");
        } catch (IOException e) {
            System.err.println("[EmailService] Brevo API request failed: " + e.getClass().getSimpleName());
            return new EmailResult(false, false, "Brevo API request failed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("[EmailService] Brevo API request was interrupted.");
            return new EmailResult(false, false, "Brevo API request was interrupted");
        }
    }

    private static String extractEmailAddress(String sender) {
        if (sender == null) return null;
        int start = sender.indexOf('<');
        int end = sender.indexOf('>');
        if (start >= 0 && end > start) {
            return sender.substring(start + 1, end).trim();
        }
        return sender.trim();
    }

    private static String safeProviderError(String body) {
        if (body == null || body.isBlank()) return "no error details returned";
        String redacted = body.replaceAll("(?i)[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", "[email]");
        redacted = redacted.replaceAll("[\\r\\n\\t]+", " ").trim();
        return redacted.length() <= 1000 ? redacted : redacted.substring(0, 1000) + "...";
    }

    static String configValue(String name, String defaultValue, Dotenv dotenv) {
        return configuredValue(System.getenv(name), dotenv.get(name), defaultValue);
    }

    static Dotenv loadDotenv(Path workingDirectory) {
        Dotenv currentDirectory = loadDotenvFrom(workingDirectory);
        String currentApiKey = currentDirectory.get("BREVO_API_KEY");
        if (currentApiKey != null && !currentApiKey.isBlank()) {
            return currentDirectory;
        }

        Path backendDirectory = workingDirectory.resolve("backend-java");
        if (Files.isDirectory(backendDirectory)) {
            Dotenv backendDirectoryEnv = loadDotenvFrom(backendDirectory);
            String backendApiKey = backendDirectoryEnv.get("BREVO_API_KEY");
            if (backendApiKey != null && !backendApiKey.isBlank()) {
                return backendDirectoryEnv;
            }
        }

        return currentDirectory;
    }

    private static Dotenv loadDotenvFrom(Path directory) {
        return Dotenv.configure()
                .directory(directory.toString())
                .ignoreIfMissing()
                .load();
    }

    static String configuredValue(String environmentValue, String dotenvValue, String defaultValue) {
        if (environmentValue != null && !environmentValue.isBlank()) return environmentValue.trim();
        if (dotenvValue != null && !dotenvValue.isBlank()) return dotenvValue.trim();
        return defaultValue;
    }

    private static String buildOtpHtmlEmail(String otpCode) {
        return "<!DOCTYPE html>"
                + "<html>"
                + "<head>"
                + "<meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width, initial-scale=1.0'>"
                + "<style>"
                + "body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; background-color: #F6F8F5; margin: 0; padding: 20px; color: #17231D; }"
                + ".container { max-width: 520px; margin: 0 auto; background: #ffffff; border-radius: 8px; overflow: hidden; border: 1px solid #E1E7E1; }"
                + ".header { background: #163D2B; padding: 24px; text-align: left; color: #ffffff; }"
                + ".header h1 { margin: 0; font-size: 18px; font-weight: 700; letter-spacing: -0.2px; }"
                + ".header p { margin: 4px 0 0; font-size: 12px; opacity: 0.8; }"
                + ".content { padding: 28px 24px; }"
                + ".otp-box { background: #E8F0E8; border: 1px solid #E1E7E1; border-radius: 6px; padding: 18px; text-align: center; margin: 24px 0; }"
                + ".otp-code { font-family: 'Courier New', monospace; font-size: 32px; font-weight: 700; letter-spacing: 8px; color: #163D2B; margin: 0; }"
                + ".validity { font-size: 12px; color: #69766D; margin-top: 8px; }"
                + ".note { font-size: 13px; color: #69766D; line-height: 1.6; margin: 20px 0; }"
                + ".footer { background: #F6F8F5; padding: 16px 24px; text-align: center; font-size: 12px; color: #69766D; border-top: 1px solid #E1E7E1; }"
                + "</style>"
                + "</head>"
                + "<body>"
                + "<div class='container'>"
                + "  <div class='header'>"
                + "    <h1>AgroPulse</h1>"
                + "    <p>Precision Irrigation Management</p>"
                + "  </div>"
                + "  <div class='content'>"
                + "    <h2 style='font-size: 16px; margin-top: 0; color: #17231D;'>Password Reset Request</h2>"
                + "    <p style='font-size: 14px; color: #17231D; line-height: 1.5;'>We received a request to reset the password for your AgroPulse account. Use the one-time verification code below to proceed:</p>"
                + "    <div class='otp-box'>"
                + "      <div class='otp-code'>" + otpCode + "</div>"
                + "      <div class='validity'>Valid for 10 minutes</div>"
                + "    </div>"
                + "    <p class='note'>If you did not request this password reset, please ignore this email. Your password will remain unchanged.</p>"
                + "  </div>"
                + "  <div class='footer'>"
                + "    &copy; AgroPulse &bull; agropulse.farm"
                + "  </div>"
                + "</div>"
                + "</body>"
                + "</html>";
    }
}
