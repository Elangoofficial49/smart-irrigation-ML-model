package com.smartirrigation.handlers;

import com.smartirrigation.Database;
import com.smartirrigation.model.IrrigationModel;
import com.smartirrigation.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;

public class IrrigationHandler extends BaseHandler {

    private final IrrigationModel model;

    public IrrigationHandler(IrrigationModel model) {
        this.model = model;
    }

    public HttpHandler predict() {
        return this::handlePredict;
    }

    public HttpHandler toggle() {
        return this::handleToggle;
    }

    public HttpHandler history() {
        return this::handleHistory;
    }

    public HttpHandler status() {
        return this::handleStatus;
    }

    public HttpHandler modelInfo() {
        return this::handleModelInfo;
    }

    /** Returns the model card: dataset, hyperparameters, test metrics and feature importance. */
    private void handleModelInfo(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (currentUser(exchange) == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }
        if (!model.isReady()) {
            sendJson(exchange, 503, Json.obj().put("error", "Irrigation model is warming up").build());
            return;
        }
        sendJson(exchange, 200, model.modelInfoJson());
    }

    /** Runs the ML model against the latest sensor reading and logs+returns the decision. */
    private void handlePredict(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String user = currentUser(exchange);
        if (user == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }
        if (!model.isReady()) {
            sendJson(exchange, 503, Json.obj().put("error", "Irrigation model is warming up").build());
            return;
        }

        Map<String, String> inputs = new HashMap<>();
        if (exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            String body = readBody(exchange);
            if (!body.isBlank()) inputs = Json.parseFlat(body);
        }

        boolean hasAnyInput = inputs.containsKey("soil_moisture") || inputs.containsKey("temperature")
                || inputs.containsKey("humidity") || inputs.containsKey("rainfall_prob");
        boolean hasAllInputs = inputs.containsKey("soil_moisture") && inputs.containsKey("temperature")
                && inputs.containsKey("humidity") && inputs.containsKey("rainfall_prob");
        if (hasAnyInput && !hasAllInputs) {
            sendJson(exchange, 400, Json.obj().put("error", "Provide soil_moisture, temperature, humidity, and rainfall_prob together").build());
            return;
        }

        try (Connection conn = Database.connect()) {
            double soilMoisture;
            double temperature;
            double humidity;
            double rainfallProb;

            if (hasAllInputs) {
                soilMoisture = parseDouble(inputs.get("soil_moisture"), Double.NaN);
                temperature = parseDouble(inputs.get("temperature"), Double.NaN);
                humidity = parseDouble(inputs.get("humidity"), Double.NaN);
                rainfallProb = parseDouble(inputs.get("rainfall_prob"), Double.NaN);
                if (!Double.isFinite(soilMoisture) || !Double.isFinite(temperature)
                        || !Double.isFinite(humidity) || !Double.isFinite(rainfallProb)) {
                    sendJson(exchange, 400, Json.obj().put("error", "Prediction inputs must be valid numbers").build());
                    return;
                }
            } else {
                try (PreparedStatement sensorPs = conn.prepareStatement(
                        "SELECT * FROM sensors WHERE username = ? ORDER BY id DESC LIMIT 1")) {
                    sensorPs.setString(1, user);
                    try (ResultSet rs = sensorPs.executeQuery()) {
                        if (!rs.next()) {
                            sendJson(exchange, 400, Json.obj().put("error", "No sensor data available yet. Simulate a reading first.").build());
                            return;
                        }
                        soilMoisture = rs.getDouble("soil_moisture");
                        temperature = rs.getDouble("temperature");
                        humidity = rs.getDouble("humidity");
                        rainfallProb = rs.getDouble("rainfall_prob");
                    }
                }
            }

            double[] result = model.predict(soilMoisture, temperature, humidity, rainfallProb);
            int predictedClass = (int) result[0];
            double confidence = result[1];
            String status = predictedClass == 1 ? "ON" : "OFF";

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO irrigation_logs (status, mode, triggered_by, confidence, "
                            + "soil_moisture, temperature, humidity, rainfall_prob, model_name) "
                            + "VALUES (?, 'auto', ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, status);
                ps.setString(2, user);
                ps.setDouble(3, confidence);
                ps.setDouble(4, soilMoisture);
                ps.setDouble(5, temperature);
                ps.setDouble(6, humidity);
                ps.setDouble(7, rainfallProb);
                ps.setString(8, model.getActiveModelName());
                ps.executeUpdate();
            }

            logAccess(user, "irrigation_decision", status, "EVALUATE_ML (confidence " + confidence + ")", exchange);

            String basedOnJson = Json.obj()
                    .put("soil_moisture", soilMoisture)
                    .put("temperature", temperature)
                    .put("humidity", humidity)
                    .put("rainfall_prob", rainfallProb)
                    .build();

            sendJson(exchange, 200, Json.obj()
                    .put("status", status)
                    .put("confidence", Math.round(confidence * 1000.0) / 1000.0)
                    .put("model", model.getActiveModelName())
                    .putRaw("based_on", basedOnJson)
                    .build());
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    /** Manual override: operator directly turns irrigation ON/OFF. */
    private void handleToggle(HttpExchange exchange) throws IOException {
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

        Map<String, String> body = Json.parseFlat(readBody(exchange));
        String state = body.getOrDefault("state", "OFF").toUpperCase();
        if (!state.equals("ON") && !state.equals("OFF")) state = "OFF";

        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO irrigation_logs (status, mode, triggered_by, confidence) VALUES (?, 'manual', ?, NULL)")) {
            ps.setString(1, state);
            ps.setString(2, user);
            ps.executeUpdate();
            logAccess(user, "irrigation_pump", state, "MANUAL_TOGGLE", exchange);
            sendJson(exchange, 200, Json.obj().put("status", state).put("mode", "manual").build());
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private void handleStatus(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        String user = currentUser(exchange);
        if (user == null) {
            sendJson(exchange, 401, Json.obj().put("error", "Not authenticated").build());
            return;
        }

        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM irrigation_logs WHERE triggered_by = ? ORDER BY id DESC LIMIT 1")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) {

            if (!rs.next()) {
                sendJson(exchange, 200, Json.obj().put("status", "OFF").put("mode", "none").build());
                return;
            }
            int logId = rs.getInt("id");
            logAccess(user, "irrigation_status", String.valueOf(logId), "READ_STATUS", exchange);
            sendJson(exchange, 200, logRowToJson(rs));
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

        StringBuilder arr = new StringBuilder("[");
        try (Connection conn = Database.connect();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM irrigation_logs WHERE triggered_by = ? ORDER BY id DESC LIMIT 30")) {
            ps.setString(1, user);
            try (ResultSet rs = ps.executeQuery()) {
            boolean first = true;
            int count = 0;
            while (rs.next()) {
                if (!first) arr.append(",");
                arr.append(logRowToJson(rs));
                first = false;
                count++;
            }
            arr.append("]");
            logAccess(user, "irrigation_history", "LIMIT_30", "READ_HISTORY (" + count + " records)", exchange);
            sendJson(exchange, 200, arr.toString());
            }
        } catch (SQLException e) {
            sendServerError(exchange, e);
        }
    }

    private String logRowToJson(ResultSet rs) throws SQLException {
        double confidence = rs.getDouble("confidence");
        boolean hasConfidence = !rs.wasNull();
        Json.Obj obj = Json.obj()
                .put("id", rs.getInt("id"))
                .put("status", rs.getString("status"))
                .put("mode", rs.getString("mode"))
                .put("triggered_by", rs.getString("triggered_by"))
                .put("created_at", rs.getString("created_at"));
        if (hasConfidence) obj.put("confidence", Math.round(confidence * 1000.0) / 1000.0);
        return obj.build();
    }

}
