package com.faisal.outreach.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Sends batches one at a time with a pause between them, which keeps a personal
 * mailbox well inside provider limits and leaves time to press Stop.
 */
public final class SendQueue implements AutoCloseable {

    public record Job(String applicationId, OutreachType action) {
    }

    public record Status(boolean running, int total, int done, int sent, int previewed, int failed, int skipped,
                         String current, String note) {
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

    SendQueue(OutreachService service, SettingsStore settings) {
        this.service = service;
        this.settings = settings;
        this.worker = new Thread(this::run, "outreach-send-queue");
        this.worker.setDaemon(true);
    }

    void start() {
        worker.start();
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

            OutreachService.Outcome outcome;
            try {
                outcome = service.deliver(job.applicationId(), job.action(), true).outcome();
            } catch (Exception e) {
                // Deleted or already sending: note it and carry on with the rest.
                System.getLogger(SendQueue.class.getName())
                        .log(System.Logger.Level.WARNING, "Queued send skipped: " + e.getMessage());
                outcome = OutreachService.Outcome.SKIPPED;
            }

            boolean limit = outcome == OutreachService.Outcome.LIMIT;
            synchronized (this) {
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
            }
            if (limit) {
                stop("Daily limit reached");
            } else if (outcome == OutreachService.Outcome.SENT || outcome == OutreachService.Outcome.FAILED) {
                pause(settings.get().rules().pauseSeconds());
            }
        }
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
