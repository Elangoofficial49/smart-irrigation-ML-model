package com.smartirrigation.handlers;

import com.smartirrigation.Database;
import com.smartirrigation.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.sql.*;
import java.util.Random;

public class SensorHandler extends BaseHandler {

    private final Random random = new Random();

    public HttpHandler latest() {
        return this::handleLatest;
    }

    public HttpHandler history() {
        return this::handleHistory;
    }

    public HttpHandler simulate() {
        return this::handleSimulate;
    }

    private void handleLatest(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String user = currentUser(exchange);
        if (user == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }

        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM sensors WHERE username = ? ORDER BY id DESC LIMIT 1")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) {

            if (!rs.next()) {
                sendJson(exchange, 200, Json.obj().put("message", "No sensor data yet").build());
                return;
            }
            int sensorId = rs.getInt("id");
            logAccess(user, "sensor_telemetry", String.valueOf(sensorId), "READ_LATEST", exchange);
            sendJson(exchange, 200, rowToJson(rs));
            }
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private void handleHistory(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String user = currentUser(exchange);
        if (user == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }

        int limit = (int) parseDouble(queryParams(exchange).getOrDefault("limit", "20"), 20);

        StringBuilder arr = new StringBuilder("[");
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM sensors WHERE username = ? ORDER BY id DESC LIMIT ?")) {
            ps.setString(1, user);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                boolean first = true;
                int count = 0;
                while (rs.next()) {
                    if (!first) arr.append(",");
                    arr.append(rowToJson(rs));
                    first = false;
                    count++;
                }
                logAccess(user, "sensor_history", "LIMIT_" + limit, "READ_HISTORY (" + count + " samples)", exchange);
            }
            arr.append("]");
            sendJson(exchange, 200, arr.toString());
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    /** Simulates a new sensor reading from "the field" (stand-in for real hardware) and stores it. */
    private void handleSimulate(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String user = currentUser(exchange);
        if (user == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }
        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            sendJson(exchange, 405, Json.obj().put("error", "Method not allowed").build());
            return;
        }

        double soilMoisture = round2(15 + random.nextDouble() * 70);
        double temperature = round2(20 + random.nextDouble() * 20);
        double humidity = round2(25 + random.nextDouble() * 65);
        double rainfallProb = round2(random.nextDouble() * 100);

        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO sensors (username, soil_moisture, temperature, humidity, rainfall_prob) VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, user);
            ps.setDouble(2, soilMoisture);
            ps.setDouble(3, temperature);
            ps.setDouble(4, humidity);
            ps.setDouble(5, rainfallProb);
            ps.executeUpdate();

            logAccess(user, "sensor_telemetry", "SIMULATED", "CREATE_SAMPLE", exchange);

            sendJson(exchange, 201, Json.obj()
                    .put("soil_moisture", soilMoisture)
                    .put("temperature", temperature)
                    .put("humidity", humidity)
                    .put("rainfall_prob", rainfallProb)
                    .build());
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private String rowToJson(ResultSet rs) throws SQLException {
        return Json.obj()
                .put("id", rs.getInt("id"))
                .put("soil_moisture", rs.getDouble("soil_moisture"))
                .put("temperature", rs.getDouble("temperature"))
                .put("humidity", rs.getDouble("humidity"))
                .put("rainfall_prob", rs.getDouble("rainfall_prob"))
                .put("recorded_at", rs.getString("recorded_at"))
                .build();
    }
}
