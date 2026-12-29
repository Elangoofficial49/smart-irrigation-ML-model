package com.smartirrigation;

import java.io.File;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

import com.smartirrigation.handlers.AdminHandler;
import com.smartirrigation.handlers.AuthHandler;
import com.smartirrigation.handlers.ChatHandler;
import com.smartirrigation.handlers.CropHandler;
import com.smartirrigation.handlers.DebugVectorHandler;
import com.smartirrigation.handlers.IrrigationHandler;
import com.smartirrigation.handlers.SensorHandler;
import com.smartirrigation.handlers.StaticFileHandler;
import com.smartirrigation.handlers.TtsHandler;
import com.smartirrigation.handlers.WeatherHandler;
import com.smartirrigation.handlers.WebhookHandler;
import com.smartirrigation.model.IrrigationModel;
import com.smartirrigation.model.VectorDatabase;
import com.sun.net.httpserver.HttpServer;


public class App {

    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("PORT", "5000"));

    public static void main(String[] args) throws Exception {
        System.out.println("Working directory: " + new File(".").getAbsolutePath());

        new File("database").mkdirs();
        Database.init();

        IrrigationModel model = new IrrigationModel();
        VectorDatabase vectorDatabase = model.getVectorDatabase();

        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.setExecutor(Executors.newFixedThreadPool(8));

        AuthHandler auth = new AuthHandler();
        SensorHandler sensors = new SensorHandler();
        IrrigationHandler irrigation = new IrrigationHandler(model);
        CropHandler crops = new CropHandler();
        WeatherHandler weather = new WeatherHandler();
        AdminHandler admin = new AdminHandler();
        WebhookHandler webhook = new WebhookHandler();

        ChatHandler chat = new ChatHandler();
        TtsHandler tts = new TtsHandler();

        // ---- Render health check ----
        server.createContext("/api/health", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, "{\"status\":\"ok\"}".getBytes().length);
            exchange.getResponseBody().write("{\"status\":\"ok\"}".getBytes());
            exchange.getResponseBody().close();
        });

        // ---- Auth ----
        server.createContext("/api/signup", auth.signup());
        server.createContext("/api/login", auth.login());
        server.createContext("/api/logout", auth.logout());
        server.createContext("/api/auth/me", auth.me());
        server.createContext("/api/auth/forgot-password/request", auth.forgotPasswordRequest());
        server.createContext("/api/auth/forgot-password/verify", auth.forgotPasswordVerify());
        server.createContext("/api/auth/forgot-password/reset", auth.forgotPasswordReset());

        // ---- Admin (Protected behind login & admin role) ----
        server.createContext("/api/admin/audit-logs", admin.auditLogs());
        server.createContext("/api/admin/users", admin.users());
        server.createContext("/api/admin/stats", admin.stats());

        // ---- Verified Inbound Webhooks ----
        server.createContext("/api/webhooks/telemetry", webhook.receiveTelemetry());

        // ---- Sensor monitoring ----
        server.createContext("/api/sensors/latest", sensors.latest());
        server.createContext("/api/sensors/history", sensors.history());
        server.createContext("/api/sensors/simulate", sensors.simulate());

        // ---- Irrigation control (ML-driven + manual) ----
        server.createContext("/api/irrigation/predict", irrigation.predict());
        server.createContext("/api/irrigation/toggle", irrigation.toggle());
        server.createContext("/api/irrigation/status", irrigation.status());
        server.createContext("/api/irrigation/history", irrigation.history());
        server.createContext("/api/irrigation/model", irrigation.modelInfo());

        // ---- Crops ----
        server.createContext("/api/crops/", crops.item());   // /api/crops/{id}  (DELETE)
        server.createContext("/api/crops", crops.collection()); // /api/crops      (GET, POST)

        // ---- Weather ----
        server.createContext("/api/weather", weather.get());

        // ---- Debug-only vector inspection ----
        String debugVectorsProperty = System.getProperty("DEBUG_VECTORS");
        String debugVectorsEnvironment = System.getenv("DEBUG_VECTORS");
        String debugVectorsSetting = debugVectorsProperty != null
                ? debugVectorsProperty
                : debugVectorsEnvironment;
        if (Boolean.parseBoolean(debugVectorsSetting)) {
            server.createContext("/debug/vectors", new DebugVectorHandler(vectorDatabase).handle());
        }

        // ---- AI Assistant Voice & Chatbot ----
        server.createContext("/api/chat", chat.handle());
        server.createContext("/api/tts", tts.get());

        // ---- Static frontend (HTML/CSS/JS) ----
        server.createContext("/", new StaticFileHandler("public"));

        server.start();
        Thread modelTraining = new Thread(() -> {
            try {
                model.train();
            } catch (RuntimeException e) {
                System.err.println("[IrrigationModel] Background training failed: " + e.getMessage());
                e.printStackTrace(System.err);
            }
        }, "irrigation-model-training");
        modelTraining.setDaemon(true);
        modelTraining.setPriority(Thread.MIN_PRIORITY);
        modelTraining.start();
        System.out.println("=================================================");
        System.out.println(" Smart Irrigation System backend running");
        System.out.println(" Open: http://localhost:" + PORT + "/");
        System.out.println("=================================================");
    }
}
