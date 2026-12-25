package com.faisal.outreach.core;

import java.util.function.UnaryOperator;

/** Live settings. Seeded from environment variables at start, editable afterwards. */
public final class SettingsStore {

    private final Revision revision;
    private final Settings start;
    private Settings current;

    SettingsStore(Settings initial, Revision revision) {
        this.start = initial;
        this.current = initial;
        this.revision = revision;
    }

    /** What the environment provided at start. */
    Settings start() {
        return start;
    }

    /** Null means nothing was changed, so the environment keeps being the source. */
    synchronized void load(Settings saved) {
        current = saved == null ? start : saved;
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
