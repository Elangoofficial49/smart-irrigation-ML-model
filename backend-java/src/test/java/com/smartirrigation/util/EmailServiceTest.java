package com.smartirrigation.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmailServiceTest {

    @Test
    void loadsBrevoKeyFromBackendEnvWhenStartedAtRepositoryRoot(@TempDir Path workingDirectory) throws Exception {
        Path backendDirectory = Files.createDirectories(workingDirectory.resolve("backend-java"));
        Files.writeString(backendDirectory.resolve(".env"), "BREVO_API_KEY=test-key-from-backend-env\n");

        assertEquals("test-key-from-backend-env", EmailService.loadDotenv(workingDirectory).get("BREVO_API_KEY"));
    }

    @Test
    void configuredValuePrefersEnvironmentThenDotenvThenDefault() {
        assertEquals("render-host", EmailService.configuredValue(" render-host ", "local-host", "default-host"));
        assertEquals("local-host", EmailService.configuredValue(" ", " local-host ", "default-host"));
        assertEquals("default-host", EmailService.configuredValue(null, null, "default-host"));
    }

    @Test
    void sendsOtpThroughBrevoApiWithKeyAndTransactionalPayload() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> apiKey = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        server.createContext("/v3/smtp/email", exchange -> {
            apiKey.set(exchange.getRequestHeaders().getFirst("api-key"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(201, -1);
            exchange.close();
        });
        server.start();

        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v3/smtp/email");
            EmailService.EmailResult result = EmailService.sendOtpEmail(
                    HttpClient.newHttpClient(),
                    endpoint,
                    "test-api-key",
                    "sender@example.com",
                    "AgroPulse",
                    "recipient@example.com",
                    "123456");

            assertTrue(result.success);
            assertEquals("test-api-key", apiKey.get());
            assertTrue(requestBody.get().contains("\"email\":\"sender@example.com\""));
            assertTrue(requestBody.get().contains("\"email\":\"recipient@example.com\""));
            assertTrue(requestBody.get().contains("\"subject\":\"Your Password Reset Code - AgroPulse\""));
            assertTrue(requestBody.get().contains("123456"));
            assertFalse(requestBody.get().contains("test-api-key"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reportsBrevoHttpErrorsWithoutReturningProviderResponseBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/smtp/email", exchange -> {
            byte[] body = "provider detail".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v3/smtp/email");
            EmailService.EmailResult result = EmailService.sendOtpEmail(
                    HttpClient.newHttpClient(),
                    endpoint,
                    "test-api-key",
                    "sender@example.com",
                    "AgroPulse",
                    "recipient@example.com",
                    "123456");

            assertFalse(result.success);
            assertTrue(result.message.contains("HTTP 401"));
            assertFalse(result.message.contains("provider detail"));
        } finally {
            server.stop(0);
        }
    }
}
