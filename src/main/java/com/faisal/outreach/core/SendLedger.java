package com.faisal.outreach.core;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Times of live sends in the last 24 hours, used to enforce the daily limit. */
public final class SendLedger {

    private final List<Instant> sends = new ArrayList<>();

    /** Takes a slot if one is free. Returns null when the limit is reached. */
    synchronized Instant tryReserve(int limit, Instant now) {
        if (countLast24h(now) >= limit) {
            return null;
        }
        sends.add(now);
        return now;
    }

    synchronized void release(Instant slot) {
        sends.remove(slot);
    }

    public synchronized int countLast24h(Instant now) {
        Instant cutoff = now.minus(Duration.ofHours(24));
        sends.removeIf(t -> t.isBefore(cutoff));
        return sends.size();
    }

    synchronized List<Instant> snapshot() {
        return new ArrayList<>(sends);
    }

    synchronized void load(List<Instant> saved) {
        sends.clear();
        sends.addAll(saved);
    }

    synchronized void merge(List<Instant> other) {
        if (other != null) {
            other.stream().filter(t -> t != null && !sends.contains(t)).forEach(sends::add);
        }
    }
}
