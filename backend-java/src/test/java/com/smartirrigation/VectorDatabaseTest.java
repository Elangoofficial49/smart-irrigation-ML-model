package com.smartirrigation;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.smartirrigation.model.TrainingData;
import com.smartirrigation.model.VectorDatabase;

class VectorDatabaseTest {

    private VectorDatabase vectorDb;

    @BeforeEach
    void setUp() {
        vectorDb = new VectorDatabase();
    }

    @Test
    void testCosineSimilarityIdenticalVectors() {
        double[] a = {1.0, 2.0, 3.0, 4.0, 5.0, 6.0};
        double sim = VectorDatabase.cosineSimilarity(a, a);
        assertEquals(1.0, sim, 0.0001, "Identical vectors must have cosine similarity of 1.0");
    }

    @Test
    void testCosineSimilarityOrthogonalVectors() {
        double[] a = {1.0, 0.0, 0.0};
        double[] b = {0.0, 1.0, 0.0};
        double sim = VectorDatabase.cosineSimilarity(a, b);
        assertEquals(0.0, sim, 0.0001, "Orthogonal vectors must have cosine similarity of 0.0");
    }

    @Test
    void testEuclideanDistanceIdenticalVectors() {
        double[] a = {10.0, 20.0, 30.0};
        double dist = VectorDatabase.euclideanDistance(a, a);
        assertEquals(0.0, dist, 0.0001, "Identical vectors must have distance 0.0");
    }

    @Test
    void testVectorIndexingAndKnnSearch() {
        double[][] x = {
            TrainingData.features(15.0, 35.0, 30.0, 5.0),  // Drought
            TrainingData.features(50.0, 25.0, 65.0, 10.0), // Optimal
            TrainingData.features(75.0, 22.0, 85.0, 60.0)  // Saturated
        };
        int[] y = {1, 0, 0};

        vectorDb.indexDataset(x, y);
        assertEquals(3, vectorDb.size());

        // Query with near-drought condition
        double[] query = TrainingData.features(16.0, 34.0, 32.0, 6.0);
        List<VectorDatabase.SearchResult> results = vectorDb.search(query, 2);

        assertNotNull(results);
        assertEquals(2, results.size());
        assertEquals(1, results.get(0).entry.label, "Nearest match for drought query must be drought pattern");
        assertTrue(results.get(0).similarity > 0.95, "Near-identical query must have similarity > 0.95");
    }

    @Test
    void testArchetypeMatching() {
        double[] droughtQuery = TrainingData.features(16.0, 37.0, 30.0, 0.0);
        VectorDatabase.ArchetypeMatch match = vectorDb.matchArchetype(droughtQuery);

        assertNotNull(match);
        assertNotNull(match.archetype);
        assertFalse(match.archetype.name.isBlank());
        assertTrue(match.similarity > 0.8, "Drought query must closely match an archetype centroid");
    }
}
