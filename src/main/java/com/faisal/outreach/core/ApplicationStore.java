package com.faisal.outreach.core;

import java.util.*;
import java.util.function.Consumer;

/** In-memory application tracker. Data lives as long as the process; use backup/restore to carry it over. */
public final class ApplicationStore {

    private final Map<String, JobApplication> applications = new LinkedHashMap<>();
    private final Set<String> busy = new HashSet<>();
    private final Revision revision;
    private final int limit;

    ApplicationStore(Revision revision, int limit) {
        this.revision = revision;
        this.limit = limit;
    }

    /** Everything, in the order it was added. */
    synchronized List<JobApplication> export() {
        return applications.values().stream().map(JobApplication::copy).toList();
    }

    /** Replaces the contents with a saved copy. Sends in progress in this process stay marked. */
    synchronized void load(List<JobApplication> saved) {
        applications.clear();
        saved.forEach(a -> applications.put(a.id, a));
    }

    synchronized void add(JobApplication application) {
        if (!applications.containsKey(application.id) && applications.size() >= limit) {
            throw OutreachException.conflict("You can track up to " + limit + " applications. Delete some first.");
        }
        applications.put(application.id, application.copy());
        revision.bump();
    }

    public synchronized Optional<JobApplication> find(String id) {
        return Optional.ofNullable(applications.get(id)).map(JobApplication::copy);
    }

    JobApplication require(String id) {
        return find(id).orElseThrow(() -> OutreachException.notFound(
                "That application is no longer here. It may have been deleted or cleared by a restart."));
    }

    /** Applies a change atomically. If the change throws, nothing is stored. */
    synchronized JobApplication update(String id, Consumer<JobApplication> change) {
        JobApplication copy = require(id);
        change.accept(copy);
        applications.put(id, copy);
        revision.bump();
        return copy.copy();
    }

    synchronized void remove(String id) {
        require(id);
        if (busy.contains(id)) {
            throw OutreachException.conflict("This email is being sent. Delete it once sending finishes.");
        }
        applications.remove(id);
        revision.bump();
    }

    /** Newest first. */
    public synchronized List<JobApplication> all() {
        List<JobApplication> list = new ArrayList<>(applications.size());
        applications.values().forEach(a -> list.add(a.copy()));
        list.sort(Comparator.comparing((JobApplication a) -> a.createdAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return list;
    }

    synchronized List<JobApplication> byEmail(String email) {
        return applications.values().stream()
                .filter(a -> a.recruiterEmail.equalsIgnoreCase(email))
                .map(JobApplication::copy)
                .toList();
    }

    /** Marks an application as being sent so that a double click cannot email a recruiter twice. */
    synchronized boolean claim(String id) {
        boolean claimed = busy.add(id);
        if (claimed) {
            revision.bump();
        }
        return claimed;
    }

    synchronized void release(String id) {
        busy.remove(id);
        revision.bump();
    }

    public synchronized boolean isBusy(String id) {
        return busy.contains(id);
    }
}
