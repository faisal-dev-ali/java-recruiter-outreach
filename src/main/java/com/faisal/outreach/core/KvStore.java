package com.faisal.outreach.core;

/** The one thing this app asks of a database: run a Redis command. */
@FunctionalInterface
public interface KvStore {

    /** @return a String, a Long, a List of these, or null */
    Object command(String... parts);
}
