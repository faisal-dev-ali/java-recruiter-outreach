package com.faisal.outreach.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Sends batches one at a time with a pause between them, which keeps a personal
 * mailbox well inside provider limits and leaves time to press Stop.
 *
 * <p>On an ordinary server a worker thread does the sending. Serverless hosts freeze threads
 * between requests, so there each request sends at most one email with {@link #take} and
 * {@link #deliver}, and the queue is saved in between.
 */
public final class SendQueue implements AutoCloseable {

    public record Job(String applicationId, OutreachType action) {
    }

    public record Status(boolean running, int total, int done, int sent, int previewed, int failed, int skipped,
                         String current, String note) {
    }

    /** The queue as saved between requests. */
    record State(List<Job> jobs, int total, int done, int sent, int previewed, int failed, int skipped,
                 String note, Instant notBefore) {
    }

    private final Deque<Job> jobs = new ArrayDeque<>();
    private final OutreachService service;
    private final SettingsStore settings;
    private final Thread worker;

    private int total;
    private int done;
    private int sent;
    private int previewed;
    private int failed;
    private int skipped;
    private String current;
    private String note = "";
    private int cancellations;
    private boolean closed;
    /** When the pause after the last email ends; used only without a worker thread. */
    private Instant notBefore;
    private boolean manual;

    SendQueue(OutreachService service, SettingsStore settings) {
        this.service = service;
        this.settings = settings;
        this.worker = new Thread(this::run, "outreach-send-queue");
        this.worker.setDaemon(true);
    }

    void start() {
        worker.start();
    }

    /** No worker thread: the caller sends with {@link #take} and {@link #deliver}. */
    void manual() {
        manual = true;
    }

    boolean isManual() {
        return manual;
    }

    synchronized State export() {
        return new State(new ArrayList<>(jobs), total, done, sent, previewed, failed, skipped, note, notBefore);
    }

    synchronized void load(State s) {
        jobs.clear();
        jobs.addAll(s.jobs());
        total = s.total();
        done = s.done();
        sent = s.sent();
        previewed = s.previewed();
        failed = s.failed();
        skipped = s.skipped();
        note = s.note();
        notBefore = s.notBefore();
        current = null;
    }

    synchronized Set<String> ids() {
        return jobs.stream().map(Job::applicationId).collect(Collectors.toSet());
    }

    /** Milliseconds until the next email may go, or -1 if nothing is waiting. */
    synchronized long waitMillis(Instant now) {
        if (jobs.isEmpty()) {
            return -1;
        }
        return notBefore == null ? 0 : Math.max(0, Duration.between(now, notBefore).toMillis());
    }

    /** The next email, if the pause since the last one is over. */
    synchronized Job take(Instant now) {
        if (current != null || waitMillis(now) != 0) {
            return null;
        }
        Job job = jobs.poll();
        current = job.applicationId();
        return job;
    }

    void deliver(Job job, Clock clock) {
        OutreachService.Outcome outcome = attempt(job);
        if (record(outcome)) {
            stop("Daily limit reached");
        } else if (pausesAfter(outcome)) {
            synchronized (this) {
                notBefore = clock.instant().plusSeconds(settings.get().rules().pauseSeconds());
            }
        }
    }

    synchronized void enqueue(List<Job> more) {
        if (more.isEmpty()) {
            return;
        }
        if (jobs.isEmpty() && current == null) {
            total = done = sent = previewed = failed = skipped = 0;
            note = "";
        }
        jobs.addAll(more);
        total += more.size();
        notifyAll();
    }

    public void cancel() {
        stop("Stopped by you");
    }

    private void stop(String reason) {
        List<Job> dropped;
        synchronized (this) {
            dropped = new ArrayList<>(jobs);
            jobs.clear();
            cancellations++;
            if (!dropped.isEmpty()) {
                total -= dropped.size();
                note = reason + ". " + dropped.size() + " not sent.";
            }
            notifyAll();
        }
        dropped.forEach(j -> service.dequeue(j.applicationId(), reason));
    }

    public synchronized Status status() {
        return new Status(current != null || !jobs.isEmpty(), total, done, sent, previewed, failed, skipped,
                current, note);
    }

    private void run() {
        while (true) {
            Job job;
            synchronized (this) {
                while (jobs.isEmpty() && !closed) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (closed) {
                    return;
                }
                job = jobs.poll();
                current = job.applicationId();
            }

            OutreachService.Outcome outcome = attempt(job);
            if (record(outcome)) {
                stop("Daily limit reached");
            } else if (pausesAfter(outcome)) {
                pause(settings.get().rules().pauseSeconds());
            }
        }
    }

    private OutreachService.Outcome attempt(Job job) {
        try {
            return service.deliver(job.applicationId(), job.action(), true).outcome();
        } catch (Exception e) {
            // Deleted or already sending: note it and carry on with the rest.
            System.getLogger(SendQueue.class.getName())
                    .log(System.Logger.Level.WARNING, "Queued send skipped: " + e.getMessage());
            return OutreachService.Outcome.SKIPPED;
        }
    }

    /** Counts one finished job; true when the daily limit stops the rest. */
    private synchronized boolean record(OutreachService.Outcome outcome) {
        boolean limit = outcome == OutreachService.Outcome.LIMIT;
        current = null;
        done++;
        switch (outcome) {
            case SENT -> sent++;
            case PREVIEW -> previewed++;
            case FAILED -> failed++;
            case SKIPPED, LIMIT -> skipped++;
        }
        if (limit) {
            note = "Daily limit reached";
        }
        return limit;
    }

    private static boolean pausesAfter(OutreachService.Outcome outcome) {
        return outcome == OutreachService.Outcome.SENT || outcome == OutreachService.Outcome.FAILED;
    }

    private synchronized void pause(int seconds) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        int seen = cancellations;
        while (!closed && !jobs.isEmpty() && seen == cancellations) {
            long remaining = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
            if (remaining <= 0) {
                return;
            }
            try {
                wait(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        notifyAll();
    }
}
