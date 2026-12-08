package com.fuelpriceapi.fuel.importing;

import java.util.ArrayList;
import java.util.List;

/** Mutable counters for one import batch. */
public final class ImportStats {
    public int read, imported, updated, ignored, failed, unmatched;
    final List<String> sampleErrors = new ArrayList<>();

    void error(String message) {
        failed++;
        if (sampleErrors.size() < 20) sampleErrors.add(message);
    }

    String errorSummary() {
        return sampleErrors.isEmpty() ? null : failed + " invalid record(s). First: " + String.join(" | ", sampleErrors);
    }

    @Override
    public String toString() {
        return "read=" + read + " imported=" + imported + " updated=" + updated + " ignored=" + ignored
                + " failed=" + failed + " unmatched=" + unmatched;
    }
}
