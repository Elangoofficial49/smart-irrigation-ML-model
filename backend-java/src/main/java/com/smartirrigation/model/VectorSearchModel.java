package com.smartirrigation.model;

import java.util.List;

/**
 * Irrigation Classifier powered by the Vector Database similarity engine.
 * Uses k-Nearest Neighbors with cosine similarity weighting to predict irrigation decisions.
 */
public class VectorSearchModel implements Classifier {

    private final VectorDatabase vectorDb;
    private final int k;

    public VectorSearchModel() {
        this(15);
    }

    public VectorSearchModel(int k) {
        this.k = k;
        this.vectorDb = new VectorDatabase();
    }

    public VectorSearchModel(VectorDatabase vectorDb, int k) {
        this.k = k;
        this.vectorDb = vectorDb;
    }

    @Override
    public String name() {
        return "Vector Database (k-NN Similarity)";
    }

    @Override
    public void fit(double[][] x, int[] y) {
        vectorDb.indexDataset(x, y);
        vectorDb.persistArchetypesToDb();
    }

    @Override
    public double predictProba(double[] x) {
        List<VectorDatabase.SearchResult> neighbors = vectorDb.search(x, k);
        if (neighbors.isEmpty()) {
            return 0.5;
        }

        double posWeight = 0.0;
        double totalWeight = 0.0;

        for (VectorDatabase.SearchResult res : neighbors) {
            // Power weighting gives higher emphasis to near-identical vectors
            double w = Math.pow(Math.max(0.01, res.similarity), 4.0);
            totalWeight += w;
            if (res.entry.label == 1) {
                posWeight += w;
            }
        }

        if (totalWeight <= 0.0) return 0.5;
        double prob = posWeight / totalWeight;
        return Math.max(0.0, Math.min(1.0, prob));
    }

    public VectorDatabase getVectorDatabase() {
        return vectorDb;
    }

    public int getK() {
        return k;
    }
}
