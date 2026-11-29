package com.smartirrigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.smartirrigation.model.IrrigationModel;

class IrrigationModelTest {

    private static IrrigationModel model;

    @BeforeAll
    static void initModel() {
        model = new IrrigationModel();
        model.train();
    }

    @Test
    void testModelTrainingAccuracy() {
        double accuracy = model.getTestAccuracy();
        assertTrue(accuracy >= 90.0, "Random forest test accuracy should exceed 90%, actual: " + accuracy);
    }

    @Test
    void testVectorDatabaseAccuracy() {
        assertNotNull(model.getVectorMetrics(), "Vector metrics should be available");
        double vectorAccuracy = model.getVectorMetrics().accuracy * 100.0;
        assertTrue(vectorAccuracy >= 88.0, "Vector DB test accuracy should exceed 88%, actual: " + vectorAccuracy);
    }

    @Test
    void testIrrigatePredictionUnderDrought() {
        // Low moisture (15%), high heat (36°C), low rain (5%)
        double[] pred = model.predict(15.0, 36.0, 35.0, 5.0);
        assertEquals(1, (int) pred[0], "Should predict IRRIGATE (1) under drought conditions");
        assertTrue(pred[1] >= 0.5, "Confidence should be >= 0.5");
    }

    @Test
    void testHoldPredictionUnderHighMoistureAndRain() {
        // High moisture (70%), rain (80%)
        double[] pred = model.predict(70.0, 24.0, 85.0, 80.0);
        assertEquals(0, (int) pred[0], "Should predict HOLD (0) when soil is saturated and rain is high");
        assertTrue(pred[1] >= 0.8, "Confidence should be high for holding");
    }

    @Test
    void testModelInfoJsonValidity() {
        String json = model.modelInfoJson();
        assertNotNull(json);
        assertTrue(json.contains("Random Forest"));
        assertTrue(json.contains("Vector Database"));
        assertTrue(json.contains("feature_importance"));
    }
}
