package com.smartirrigation.handlers;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import com.smartirrigation.model.VectorDatabase;
import com.smartirrigation.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

/** Debug-only HTTP handler for inspecting the embedded vector database. */
public class DebugVectorHandler extends BaseHandler {
    private final VectorDatabase vectorDatabase;

    public DebugVectorHandler(VectorDatabase vectorDatabase) {
        this.vectorDatabase = vectorDatabase;
    }

    public HttpHandler handle() {
        return this::handleRequest;
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        if (handlePreflight(exchange)) return;
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");
            sendJson(exchange, 405, Json.obj().put("error", "Method Not Allowed").build());
            return;
        }

        StringBuilder result = new StringBuilder("[");
        List<VectorDatabase.VectorEntry> entries = vectorDatabase.getAll();
        for (int i = 0; i < entries.size(); i++) {
            VectorDatabase.VectorEntry entry = entries.get(i);
            if (i > 0) result.append(",");
            result.append("{")
                    .append("\"id\":").append(entry.id).append(",")
                    .append("\"description\":");
            if (entry.description == null) {
                result.append("null");
            } else {
                result.append("\"").append(Json.escape(entry.description)).append("\"");
            }
            result.append(",\"dimension\":").append(entry.normalizedVector.length)
                    .append(",\"vector_preview\":[");
            int previewLength = Math.min(5, entry.normalizedVector.length);
            for (int j = 0; j < previewLength; j++) {
                if (j > 0) result.append(",");
                result.append(String.format(Locale.ROOT, "%.10f", entry.normalizedVector[j]));
            }
            result.append("]}");
        }
        result.append("]");
        sendJson(exchange, 200, result.toString());
    }
}
