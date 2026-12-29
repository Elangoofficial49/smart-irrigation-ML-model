/**
 * ==========================================================================
 * AgroPulse Unified API & Data Access Layer
 * ==========================================================================
 * Connects to live Java backend endpoints with graceful offline mock fallbacks.
 * Documented with expected URLs, methods, request bodies, and response JSON shapes.
 */

(function (window) {
  "use strict";

  const AgroPulse = window.AgroPulse || {};
  window.AgroPulse = AgroPulse;

  const API_BASE = (window.location.protocol.startsWith("http") && !window.location.host.includes("github.io"))
    ? ""
    : "https://smart-irrigation-system-znj7.onrender.com";

  /**
   * Generic Authenticated API Fetch Wrapper
   */
  async function request(path, options = {}) {
    const headers = options.headers || {};
    if (!headers["Content-Type"] && !(options.body instanceof FormData)) {
      headers["Content-Type"] = "application/json";
    }

    const token = AgroPulse.getToken ? AgroPulse.getToken() : localStorage.getItem("token");
    if (token) {
      headers["Authorization"] = "Bearer " + token;
    }

    const response = await fetch(API_BASE + path, {
      ...options,
      headers,
      credentials: "same-origin"
    });

    if (response.status === 401 && path !== "/api/login") {
      if (typeof AgroPulse.logout === "function") {
        AgroPulse.logout();
      }
      throw new Error("Session expired. Please sign in again.");
    }

    let data = {};
    try {
      data = await response.json();
    } catch (e) {
      data = {};
    }

    if (!response.ok) {
      throw new Error(data.error || `HTTP ${response.status}: Request failed`);
    }

    return data;
  }

  // ==========================================================================
  // 1. SENSOR TELEMETRY API
  // ==========================================================================

  /**
   * Fetch Latest Capacitive Field Probe #1 Reading
   * Endpoint: GET /api/sensors/latest
   * Expected Response: {
   *   "id": 105,
   *   "soil_moisture": 42.5,
   *   "temperature": 28.0,
   *   "humidity": 60.0,
   *   "rainfall_prob": 10.0,
   *   "recorded_at": "2026-11-04 09:44:00"
   * }
   */
  async function getLatestSensorReading() {
    const data = await request("/api/sensors/latest");
    return data && data.soil_moisture != null ? data : null;
  }

  /**
   * Fetch Historical Sensor Telemetry
   * Endpoint: GET /api/sensors/history?limit={limit}
   * Expected Response: Array of sensor objects sorted newest first
   */
  async function getSensorHistory(limit = 50) {
    const safeLimit = Math.max(1, Math.min(500, Number.parseInt(limit, 10) || 50));
    const data = await request(`/api/sensors/history?limit=${safeLimit}`);
    return Array.isArray(data) ? data : [];
  }

  /**
   * Trigger Simulated Probe Reading
   * Endpoint: POST /api/sensors/simulate
   * Expected Response: { "soil_moisture": 42.5, "temperature": 28.0, "humidity": 60.0, "rainfall_prob": 10.0 }
   */
  async function simulateSensorReading() {
    return await request("/api/sensors/simulate", { method: "POST" });
  }

  /**
   * User alert thresholds are a browser preference; the backend has no thresholds endpoint.
   */
  async function getAlertThresholds() {
    try {
      const stored = localStorage.getItem("agropulse_thresholds");
      if (stored) return JSON.parse(stored);
    } catch (e) {}
    return {
      soilCritical: 35,
      tempMin: 20,
      tempMax: 34,
      humMin: 40,
      humMax: 75
    };
  }

  async function saveAlertThresholds(thresholds) {
    localStorage.setItem("agropulse_thresholds", JSON.stringify(thresholds));
    return { success: true, thresholds };
  }

  // ==========================================================================
  // 2. IRRIGATION CONTROL API
  // ==========================================================================

  /**
   * Fetch Irrigation Pump State
   * Endpoint: GET /api/irrigation/status
   * Expected Response: {
   *   "status": "OFF",
   *   "mode": "auto",
   *   "confidence": 0.97,
   *   "triggered_by": "system",
   *   "started_at": null
   * }
   */
  async function getIrrigationStatus() {
    return await request("/api/irrigation/status");
  }

  /**
   * Actuate Pump State (ON / OFF)
   * Endpoint: POST /api/irrigation/toggle
   * Request Body: { "state": "ON" | "OFF" }
   * Expected Response: { "status": "ON", "mode": "manual" }
   */
  async function toggleIrrigation(status) {
    const state = String(status).toUpperCase();
    return await request("/api/irrigation/toggle", {
      method: "POST",
      body: JSON.stringify({ state })
    });
  }

  /**
   * Fetch Irrigation History Log
   * Endpoint: GET /api/irrigation/history
   * Expected Response: Array of irrigation log records
   */
  async function getIrrigationHistory() {
    const data = await request("/api/irrigation/history");
    return Array.isArray(data) ? data : [];
  }

  // ==========================================================================
  // 3. ML PREDICTION API
  // ==========================================================================

  /**
   * Run Random Forest Irrigation Decision Model
   * Endpoint: POST /api/irrigation/predict
   * Optional Body: { soil_moisture: 42.5, temperature: 28.0, humidity: 60.0, rainfall_prob: 10.0 }
   * Expected Response: {
   *   "status": "OFF",
   *   "confidence": 0.9625,
   *   "model": "Random Forest",
   *   "based_on": { "soil_moisture": 42.5, "temperature": 28.0, "humidity": 60.0, "rainfall_prob": 10.0 }
   * }
   */
  async function predictIrrigation(inputs = null) {
    const options = { method: "POST" };
    if (inputs) options.body = JSON.stringify(inputs);
    return await request("/api/irrigation/predict", options);
  }

  // ==========================================================================
  // 4. CROP MANAGEMENT API (CropHandler.java)
  // ==========================================================================

  /**
   * Fetch Registered Crop Plots
   * Endpoint: GET /api/crops
   */
  async function getCropPlots() {
    const data = await request("/api/crops");
    return Array.isArray(data) ? data : (Array.isArray(data.crops) ? data.crops : []);
  }

  /**
   * Create New Crop Plot
   * Endpoint: POST /api/crops
   */
  async function createCropPlot(plotData) {
    return await request("/api/crops", {
      method: "POST",
      body: JSON.stringify(plotData)
    });
  }

  /**
   * Update Existing Crop Plot
   * Endpoint: PUT /api/crops/{id}
   */
  async function updateCropPlot(id, plotData) {
    return await request(`/api/crops/${encodeURIComponent(id)}`, {
      method: "PUT",
      body: JSON.stringify(plotData)
    });
  }

  /**
   * Save Crop Plot (handles either Create or Update)
   */
  async function saveCropPlot(plotData) {
    if (plotData.id && String(plotData.id).trim() !== "") {
      return await updateCropPlot(plotData.id, plotData);
    } else {
      return await createCropPlot(plotData);
    }
  }

  /**
   * Delete Crop Plot
   * Endpoint: DELETE /api/crops/{id}
   */
  async function deleteCropPlot(id) {
    return await request(`/api/crops/${encodeURIComponent(id)}`, {
      method: "DELETE"
    });
  }

  /**
   * Model Info Card
   * Endpoint: GET /api/irrigation/model
   */
  async function getModelInfo() {
    return await request("/api/irrigation/model");
  }

  // Expose API module
  AgroPulse.api = {
    getLatestSensorReading,
    getSensorHistory,
    simulateSensorReading,
    getAlertThresholds,
    saveAlertThresholds,
    getIrrigationStatus,
    toggleIrrigation,
    getIrrigationHistory,
    predictIrrigation,
    getCropPlots,
    createCropPlot,
    updateCropPlot,
    saveCropPlot,
    deleteCropPlot,
    getModelInfo
  };

  // Compatibility alias
  AgroPulse.apiFetch = request;
})(window);

