package com.faisal.outreach.core;

import java.util.concurrent.atomic.AtomicLong;

/** Bumped on every change, so open browser tabs know when to reload. Zero means untouched since start. */
public final class Revision {

    private final AtomicLong value = new AtomicLong();

    void bump() {
        value.incrementAndGet();
    }

    public long get() {
        return value.get();
    }
}
