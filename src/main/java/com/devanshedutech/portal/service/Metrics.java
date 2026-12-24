package com.devanshedutech.portal.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The scores a model's predictions are judged by. Computed here, on the server, from the
 * student's predictions and labels they never see. Formulas match scikit-learn's.
 */
public final class Metrics {

    public static final Set<String> CLASSIFICATION = Set.of("accuracy", "f1", "roc_auc");
    public static final Set<String> REGRESSION = Set.of("mae", "rmse", "r2");

    private Metrics() {}

    public static boolean higherIsBetter(String metric) {
        return !"mae".equals(metric) && !"rmse".equals(metric);
    }

    /** "1", "1.0" and " 1 " are the same class label. */
    public static String label(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        Double d = Scoring.parseNumber(s);
        if (d != null && d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf(d.longValue());
        if ("true".equalsIgnoreCase(s)) return "1";
        if ("false".equalsIgnoreCase(s)) return "0";
        return s;
    }

    public static double accuracy(List<String> truth, List<String> predicted) {
        int right = 0;
        for (int i = 0; i < truth.size(); i++) if (truth.get(i).equals(predicted.get(i))) right++;
        return truth.isEmpty() ? 0 : (double) right / truth.size();
    }

    /** F1 of the positive class for two classes (the larger label is positive); macro-averaged for more. */
    public static double f1(List<String> truth, List<String> predicted) {
        Set<String> classes = new LinkedHashSet<>(truth);
        classes.addAll(predicted);
        List<String> sorted = classes.stream().sorted(Metrics::compareLabels).toList();
        if (new LinkedHashSet<>(truth).size() <= 2 && sorted.size() <= 2) return f1For(sorted.get(sorted.size() - 1), truth, predicted);
        double sum = 0;
        for (String c : sorted) sum += f1For(c, truth, predicted);
        return sum / sorted.size();
    }

    private static double f1For(String positive, List<String> truth, List<String> predicted) {
        int tp = 0, fp = 0, fn = 0;
        for (int i = 0; i < truth.size(); i++) {
            boolean t = positive.equals(truth.get(i)), p = positive.equals(predicted.get(i));
            if (t && p) tp++; else if (!t && p) fp++; else if (t) fn++;
        }
        return tp == 0 ? 0 : 2.0 * tp / (2.0 * tp + fp + fn);
    }

    static int compareLabels(String a, String b) {
        Double x = Scoring.parseNumber(a), y = Scoring.parseNumber(b);
        return x != null && y != null ? Double.compare(x, y) : a.compareTo(b);
    }

    /**
     * Area under the ROC curve for two classes, from scores (probabilities work, so do 0/1
     * guesses). Tied scores share their rank, as in the Mann-Whitney statistic.
     */
    public static double rocAuc(List<String> truth, List<Double> scores) {
        List<String> classes = new LinkedHashSet<>(truth).stream().sorted(Metrics::compareLabels).toList();
        if (classes.size() != 2) return Double.NaN;
        String positive = classes.get(1);
        int n = truth.size();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        order.sort(Comparator.comparingDouble(scores::get));
        double[] rank = new double[n];
        for (int i = 0; i < n; ) {
            int j = i;
            while (j + 1 < n && scores.get(order.get(j + 1)).equals(scores.get(order.get(i)))) j++;
            double shared = (i + j) / 2.0 + 1;
            for (int k = i; k <= j; k++) rank[order.get(k)] = shared;
            i = j + 1;
        }
        double sumPositive = 0;
        long positives = 0;
        for (int i = 0; i < n; i++) if (positive.equals(truth.get(i))) { sumPositive += rank[i]; positives++; }
        long negatives = n - positives;
        return (sumPositive - positives * (positives + 1) / 2.0) / (positives * negatives);
    }

    public static double mae(List<Double> truth, List<Double> predicted) {
        double sum = 0;
        for (int i = 0; i < truth.size(); i++) sum += Math.abs(truth.get(i) - predicted.get(i));
        return truth.isEmpty() ? 0 : sum / truth.size();
    }

    public static double rmse(List<Double> truth, List<Double> predicted) {
        double sum = 0;
        for (int i = 0; i < truth.size(); i++) sum += Math.pow(truth.get(i) - predicted.get(i), 2);
        return truth.isEmpty() ? 0 : Math.sqrt(sum / truth.size());
    }

    public static double r2(List<Double> truth, List<Double> predicted) {
        double mean = truth.stream().mapToDouble(d -> d).average().orElse(0), residual = 0, total = 0;
        for (int i = 0; i < truth.size(); i++) {
            residual += Math.pow(truth.get(i) - predicted.get(i), 2);
            total += Math.pow(truth.get(i) - mean, 2);
        }
        return total == 0 ? 0 : 1 - residual / total;
    }
}
