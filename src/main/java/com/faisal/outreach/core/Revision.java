package com.faisal.outreach.core;

import java.util.concurrent.atomic.AtomicLong;

/** Bumped on every change, so open browser tabs know when to reload. Zero means untouched since start. */
public final class Revision {

    private final AtomicLong value = new AtomicLong();

    void bump() {
        value.incrementAndGet();
    }

    /** Used when data saved by another copy of the app is loaded. */
    void set(long saved) {
        value.set(saved);
    }

    public long get() {
        return value.get();
    }
}
