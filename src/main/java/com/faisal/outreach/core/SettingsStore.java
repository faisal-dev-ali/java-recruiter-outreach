package com.faisal.outreach.core;

import java.util.function.UnaryOperator;

/** Live settings. Seeded from environment variables at start, editable afterwards. */
public final class SettingsStore {

    private final Revision revision;
    private Settings current;

    SettingsStore(Settings initial, Revision revision) {
        this.current = initial;
        this.revision = revision;
    }

    public synchronized Settings get() {
        return current;
    }

    synchronized Settings update(UnaryOperator<Settings> change) {
        current = change.apply(current);
        revision.bump();
        return current;
    }
}
