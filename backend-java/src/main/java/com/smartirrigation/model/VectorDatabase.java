package com.smartirrigation.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.smartirrigation.Database;
import com.smartirrigation.util.Json;

/**
 * Embedded Vector Database & Similarity Index for Agronomic Patterns.
 *
 * Implements high-dimensional vector storage, cosine similarity indexing,
 * k-Nearest Neighbors (k-NN) pattern search, and persistence to PostgreSQL / H2.
 */
public class VectorDatabase {

    public static final int DIMENSION = 6;

    // Feature normalization bounds across [soil_moisture, temperature, humidity, rainfall_prob, et_stress, drought_flag]
    private final double[] featMins = new double[DIMENSION];
    private final double[] featMaxs = new double[DIMENSION];
    private boolean boundsFitted = false;

    private final List<VectorEntry> entries = new ArrayList<>();
    private final List<ArchetypeCentroid> archetypes = new ArrayList<>();

    public static class VectorEntry {
        public final int id;
        public final double[] rawValues;
        public final double[] normalizedVector;
        public final int label; // 1 = irrigate, 0 = hold
        public final String archetype;
        public final String description;

        public VectorEntry(int id, double[] rawValues, double[] normalizedVector, int label, String archetype, String description) {
            this.id = id;
            this.rawValues = rawValues != null ? rawValues.clone() : new double[0];
            this.normalizedVector = normalizedVector != null ? normalizedVector.clone() : new double[0];
            this.label = label;
            this.archetype = archetype;
            this.description = description;
        }

        /** Returns a compact entry summary without exposing the full embedding. */
        @Override
        public String toString() {
            return "VectorEntry{id=" + id
                    + ", description=" + (description != null ? "\"" + description + "\"" : "null")
                    + ", dimension=" + normalizedVector.length + "}";
        }

        public String toJson() {
            return Json.obj()
                    .put("id", id)
                    .put("label", label == 1 ? "IRRIGATE" : "HOLD")
                    .put("archetype", archetype)
                    .put("description", description)
                    .put("soil_moisture", rawValues.length > 0 ? Double.valueOf(Math.round(rawValues[0] * 10.0) / 10.0) : null)
                    .put("temperature", rawValues.length > 1 ? Double.valueOf(Math.round(rawValues[1] * 10.0) / 10.0) : null)
                    .put("humidity", rawValues.length > 2 ? Double.valueOf(Math.round(rawValues[2] * 10.0) / 10.0) : null)
                    .put("rainfall_prob", rawValues.length > 3 ? Double.valueOf(Math.round(rawValues[3] * 10.0) / 10.0) : null)
                    .build();
        }
    }

    public static class SearchResult {
        public final VectorEntry entry;
        public final double similarity; // Cosine similarity in [0, 1]
        public final double distance;   // Euclidean distance

        public SearchResult(VectorEntry entry, double similarity, double distance) {
            this.entry = entry;
            this.similarity = similarity;
            this.distance = distance;
        }

        public String toJson() {
            return Json.obj()
                    .putRaw("pattern", entry.toJson())
                    .put("similarity_pct", Math.round(similarity * 1000.0) / 10.0)
                    .put("distance", Math.round(distance * 1000.0) / 1000.0)
                    .build();
        }
    }

    public static class ArchetypeCentroid {
        public final String name;
        public final String description;
        public final int recommendedLabel;
        public final double[] centroidRaw;
        public double[] centroidNormalized;

        public ArchetypeCentroid(String name, String description, int recommendedLabel, double[] centroidRaw) {
            this.name = name;
            this.description = description;
            this.recommendedLabel = recommendedLabel;
            this.centroidRaw = centroidRaw;
        }
    }

    public VectorDatabase() {
        initArchetypes();
    }

    private void initArchetypes() {
        // Defined core agronomic archetypes: [moisture, temp, humidity, rain, et_stress, drought]
        archetypes.add(new ArchetypeCentroid(
                "CRITICAL_WILTING_DROUGHT",
                "Severe root-zone moisture depletion under high evaporative demand",
                1,
                TrainingData.features(18.0, 36.0, 35.0, 5.0)
        ));
        archetypes.add(new ArchetypeCentroid(
                "HEAT_STRESS_IRRIGATE",
                "Elevated temperature and vapor pressure deficit requiring cooling irrigation",
                1,
                TrainingData.features(32.0, 38.0, 40.0, 10.0)
        ));
        archetypes.add(new ArchetypeCentroid(
                "OPTIMAL_VEGETATIVE_HOLD",
                "Soil moisture comfortably within field capacity; healthy root uptake",
                0,
                TrainingData.features(52.0, 27.0, 62.0, 15.0)
        ));
        archetypes.add(new ArchetypeCentroid(
                "HIGH_RAIN_PROBABILITY_HOLD",
                "Impending rainfall forecast eliminates artificial irrigation demand",
                0,
                TrainingData.features(38.0, 26.0, 78.0, 75.0)
        ));
        archetypes.add(new ArchetypeCentroid(
                "SATURATED_ROOTZONE_HOLD",
                "Moisture near or exceeding field capacity; risk of anaerobic root asphyxiation",
                0,
                TrainingData.features(72.0, 25.0, 85.0, 40.0)
        ));
        archetypes.add(new ArchetypeCentroid(
                "MODERATE_MAINTENANCE_IRRIGATE",
                "Gradual depletion approaching management allowed depletion (MAD)",
                1,
                TrainingData.features(28.0, 31.0, 48.0, 15.0)
        ));
    }

    /**
     * Fits the min-max normalization bounds using the training matrix.
     */
    public synchronized void fitBounds(double[][] x) {
        if (x == null || x.length == 0) return;
        int d = x[0].length;
        Arrays.fill(featMins, Double.MAX_VALUE);
        Arrays.fill(featMaxs, -Double.MAX_VALUE);

        for (double[] row : x) {
            for (int j = 0; j < d; j++) {
                if (row[j] < featMins[j]) featMins[j] = row[j];
                if (row[j] > featMaxs[j]) featMaxs[j] = row[j];
            }
        }
        for (int j = 0; j < d; j++) {
            if (featMaxs[j] <= featMins[j]) {
                featMaxs[j] = featMins[j] + 1.0;
            }
        }
        boundsFitted = true;

        // Normalize archetype centroids with fitted bounds
        for (ArchetypeCentroid arch : archetypes) {
            arch.centroidNormalized = normalizeVector(arch.centroidRaw);
        }
    }

    /**
     * Normalizes a raw 6-dim feature vector into [0, 1]^6.
     */
    public double[] normalizeVector(double[] raw) {
        double[] norm = new double[DIMENSION];
        for (int j = 0; j < DIMENSION; j++) {
            double min = boundsFitted ? featMins[j] : 0.0;
            double max = boundsFitted ? featMaxs[j] : 100.0;
            double diff = max - min;
            if (diff <= 0.00001) diff = 1.0;
            norm[j] = Math.max(0.0, Math.min(1.0, (raw[j] - min) / diff));
        }
        return norm;
    }

    /**
     * Populates the vector database from training samples.
     */
    public synchronized void indexDataset(double[][] x, int[] y) {
        fitBounds(x);
        entries.clear();

        for (int i = 0; i < x.length; i++) {
            double[] norm = normalizeVector(x[i]);
            String arch = classifyArchetypeName(norm);
            String desc = (y[i] == 1 ? "Irrigation required" : "Hydration holding") + " under " + arch.toLowerCase().replace('_', ' ');
            entries.add(new VectorEntry(i + 1, x[i], norm, y[i], arch, desc));
        }

        System.out.printf(Locale.ROOT, "[VectorDatabase] Indexed %d feature vectors across %d dimensions.%n",
                entries.size(), DIMENSION);
    }

    /**
     * Performs k-Nearest Neighbors vector similarity search using Cosine Similarity.
     */
    public synchronized List<SearchResult> search(double[] rawQuery, int k) {
        if (rawQuery == null) {
            return Collections.emptyList();
        }
        double[] queryNorm = normalizeVector(rawQuery);
        List<SearchResult> results = new ArrayList<>(entries.size());

        for (VectorEntry entry : entries) {
            double sim = cosineSimilarity(queryNorm, entry.normalizedVector);
            double dist = euclideanDistance(queryNorm, entry.normalizedVector);
            results.add(new SearchResult(entry, sim, dist));
        }

        results.sort(Comparator.comparingDouble((SearchResult r) -> r.similarity).reversed());

        int limit = k <= 0 ? 0 : Math.min(k, results.size());
        return results.subList(0, limit);
    }

    /**
     * Finds the closest agronomic archetype for an incoming reading.
     */
    public ArchetypeMatch matchArchetype(double[] rawQuery) {
        double[] norm = normalizeVector(rawQuery);
        ArchetypeCentroid best = null;
        double maxSim = -1.0;

        for (ArchetypeCentroid arch : archetypes) {
            double sim = cosineSimilarity(norm, arch.centroidNormalized != null ? arch.centroidNormalized : normalizeVector(arch.centroidRaw));
            if (sim > maxSim) {
                maxSim = sim;
                best = arch;
            }
        }

        if (best == null && !archetypes.isEmpty()) {
            best = archetypes.get(0);
            maxSim = 0.5;
        }

        return new ArchetypeMatch(best, maxSim);
    }

    private String classifyArchetypeName(double[] normalizedVector) {
        ArchetypeCentroid best = null;
        double maxSim = -1.0;
        for (ArchetypeCentroid arch : archetypes) {
            double[] centroidNorm = arch.centroidNormalized != null ? arch.centroidNormalized : normalizeVector(arch.centroidRaw);
            double sim = cosineSimilarity(normalizedVector, centroidNorm);
            if (sim > maxSim) {
                maxSim = sim;
                best = arch;
            }
        }
        return best != null ? best.name : "STANDARD_PATTERN";
    }

    public static class ArchetypeMatch {
        public final ArchetypeCentroid archetype;
        public final double similarity;

        public ArchetypeMatch(ArchetypeCentroid archetype, double similarity) {
            this.archetype = archetype;
            this.similarity = similarity;
        }
    }

    /**
     * Persists archetype vectors and representative patterns into the database table `vector_patterns`.
     */
    public synchronized void persistArchetypesToDb() {
        try (Connection conn = Database.connect(); Statement st = conn.createStatement()) {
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

            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM vector_patterns")) {
                if (rs.next() && rs.getInt(1) >= archetypes.size()) {
                    return; // Already persisted
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO vector_patterns (archetype, vector_data, label, confidence, description) VALUES (?, ?, ?, ?, ?)")) {
                for (ArchetypeCentroid arch : archetypes) {
                    double[] norm = arch.centroidNormalized != null ? arch.centroidNormalized : normalizeVector(arch.centroidRaw);
                    StringBuilder sb = new StringBuilder("[");
                    for (int i = 0; i < norm.length; i++) {
                        if (i > 0) sb.append(",");
                        sb.append(String.format(Locale.ROOT, "%.4f", norm[i]));
                    }
                    sb.append("]");

                    ps.setString(1, arch.name);
                    ps.setString(2, sb.toString());
                    ps.setInt(3, arch.recommendedLabel);
                    ps.setDouble(4, 0.96);
                    ps.setString(5, arch.description);
                    ps.addBatch();
                }
                ps.executeBatch();
                System.out.println("[VectorDatabase] Persisted " + archetypes.size() + " archetype vector patterns to database.");
            }
        } catch (SQLException e) {
            System.err.println("[VectorDatabase] Warning: Could not persist vector patterns to DB: " + e.getMessage());
        }
    }

    /** Prints the stored entry count and a compact preview containing only the first five vector values. */
    public synchronized void printAll() {
        System.out.println("VectorDatabase total count: " + entries.size());
        for (VectorEntry entry : entries) {
            System.out.print("  id=" + entry.id
                    + ", description=" + (entry.description != null ? "\"" + entry.description + "\"" : "null")
                    + ", dimension=" + entry.normalizedVector.length
                    + ", first_5_values=[");
            int previewLength = Math.min(5, entry.normalizedVector.length);
            for (int i = 0; i < previewLength; i++) {
                if (i > 0) System.out.print(", ");
                System.out.printf(Locale.ROOT, "%.4f", entry.normalizedVector[i]);
            }
            System.out.println("]");
        }
    }

    /** Returns an immutable snapshot containing all currently stored vector entries. */
    public synchronized List<VectorEntry> getAll() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    /**
     * Writes every entry as pretty-printed JSON with the entry id, description, and full normalized vector.
     *
     * @param filePath destination path
     * @throws IOException if the file cannot be written
     */
    public synchronized void exportToJson(String filePath) throws IOException {
        if (filePath == null || filePath.isBlank()) {
            throw new IOException("Export file path must not be null or blank");
        }

        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < entries.size(); i++) {
            VectorEntry entry = entries.get(i);
            if (i > 0) json.append(",");
            json.append(System.lineSeparator()).append("  {")
                    .append(System.lineSeparator()).append("    \"id\": ").append(entry.id).append(",")
                    .append(System.lineSeparator()).append("    \"description\": ");
            if (entry.description == null) {
                json.append("null");
            } else {
                json.append("\"").append(escapeJson(entry.description)).append("\"");
            }
            json.append(",").append(System.lineSeparator()).append("    \"vector\": [");
            for (int j = 0; j < entry.normalizedVector.length; j++) {
                if (j > 0) json.append(", ");
                json.append(String.format(Locale.ROOT, "%.10f", entry.normalizedVector[j]));
            }
            json.append("]").append(System.lineSeparator()).append("  }");
        }
        if (!entries.isEmpty()) json.append(System.lineSeparator());
        json.append("]");
        Files.writeString(Path.of(filePath), json.toString(), StandardCharsets.UTF_8);
    }

    private static String escapeJson(String value) {
        StringBuilder escaped = new StringBuilder();
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"': escaped.append("\\\""); break;
                case '\\': escaped.append("\\\\"); break;
                case '\n': escaped.append("\\n"); break;
                case '\r': escaped.append("\\r"); break;
                case '\t': escaped.append("\\t"); break;
                case '\b': escaped.append("\\b"); break;
                case '\f': escaped.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        escaped.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        escaped.append(c);
                    }
            }
        }
        return escaped.toString();
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized List<ArchetypeCentroid> getArchetypes() {
        return archetypes;
    }

    // =========================================================================
    // Vector Math Utilities
    // =========================================================================

    public static double cosineSimilarity(double[] u, double[] v) {
        if (u == null || v == null || u.length != v.length) return 0.0;
        double dot = 0.0;
        double normU = 0.0;
        double normV = 0.0;
        for (int i = 0; i < u.length; i++) {
            dot += u[i] * v[i];
            normU += u[i] * u[i];
            normV += v[i] * v[i];
        }
        if (normU <= 0.0 || normV <= 0.0) return 0.0;
        double sim = dot / (Math.sqrt(normU) * Math.sqrt(normV));
        return Math.max(0.0, Math.min(1.0, sim));
    }

    public static double euclideanDistance(double[] u, double[] v) {
        if (u == null || v == null || u.length != v.length) return Double.MAX_VALUE;
        double sum = 0.0;
        for (int i = 0; i < u.length; i++) {
            double d = u[i] - v[i];
            sum += d * d;
        }
        return Math.sqrt(sum);
    }
}
