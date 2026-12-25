package com.faisal.outreach.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Keeps one {@link OutreachApp} per user, created the first time they need it. A request can only
 * ever reach the workspace of the account id the server itself took from the session.
 *
 * <p>With a shared database, what is held here is only a working copy: {@link #read} brings it up
 * to date first, and {@link #change} also locks it and saves the result.
 */
public final class Workspaces implements AutoCloseable {

    /** What only the server owner starts with: the configured mail login, resume, log and AI key. */
    public record Owner(Settings settings, String resumeName, byte[] resume, OutreachLogService log,
                        Requests.AiChange ai) {

        public Owner(Settings settings, String resumeName, byte[] resume, OutreachLogService log) {
            this(settings, resumeName, resume, log, null);
        }
    }

    private static final class Slot {
        private final OutreachApp app;
        /** Version of the saved copy this one was loaded from or written as. */
        private String version;
        private String saved;
        private Set<String> files = new HashSet<>();
        /** Set when saving failed, so that nothing more is written from this copy. */
        private boolean dropped;

        private Slot(OutreachApp app) {
            this.app = app;
        }
    }

    private static final int GUEST_APPLICATIONS = 500;
    private static final int GUEST_RESUMES = 3;
    private static final int MAX_STEPS_PER_RUN = 100;

    private final Accounts accounts;
    private final Owner owner;
    private final MailGateway mail;
    private final SmtpGuard guardedMail;
    private final Clock clock;
    private final AiTransport ai;
    private final SharedData data;
    private final Map<String, Slot> slots = new HashMap<>();
    private ScheduledExecutorService scheduler;
    private long lastOpenRun;
    private boolean closed;

    public Workspaces(Accounts accounts, Owner owner, MailGateway mail, SmtpGuard.Resolver resolver, Clock clock) {
        this(accounts, owner, mail, resolver, clock, AiTransport.http());
    }

    public Workspaces(Accounts accounts, Owner owner, MailGateway mail, SmtpGuard.Resolver resolver, Clock clock,
                      AiTransport ai) {
        this(accounts, owner, mail, resolver, clock, ai, null);
    }

    /** @param data where workspaces are saved; null keeps them in this process's memory only */
    public Workspaces(Accounts accounts, Owner owner, MailGateway mail, SmtpGuard.Resolver resolver, Clock clock,
                      AiTransport ai, SharedData data) {
        this.ai = ai;
        this.accounts = accounts;
        this.owner = owner;
        this.mail = mail;
        this.guardedMail = new SmtpGuard(mail, resolver);
        this.clock = clock;
        this.data = data;
    }

    public synchronized Workspaces start() {
        // With a database there are no background threads: requests move things along.
        if (data == null) {
            scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "outreach-scheduler");
                thread.setDaemon(true);
                return thread;
            });
            scheduler.scheduleWithFixedDelay(this::releaseScheduled, 2, 5, TimeUnit.SECONDS);
        }
        return this;
    }

    public OutreachApi api(String accountId) {
        return read(accountId, OutreachApp::api);
    }

    public AiService ai(String accountId) {
        return read(accountId, OutreachApp::ai);
    }

    /** Runs work that changes nothing, on an up-to-date copy. */
    public <T> T read(String accountId, Function<OutreachApp, T> work) {
        Slot slot = slot(accountId);
        if (data != null) {
            refresh(accountId, slot);
        }
        return work.apply(slot.app);
    }

    /** Runs work that may change something, and saves what it changed. */
    public <T> T change(String accountId, Function<OutreachApp, T> work) {
        if (data == null) {
            return work.apply(slot(accountId).app);
        }
        return locked(accountId, slot -> work.apply(slot.app));
    }

    private <T> T locked(String accountId, Function<Slot, T> work) {
        return data.locked(name(accountId), () -> {
            Slot slot = slot(accountId);
            refresh(accountId, slot);
            try {
                return work.apply(slot);
            } finally {
                // Also after a refusal: part of the work may already have happened.
                save(accountId, slot);
            }
        });
    }

    private synchronized Slot slot(String accountId) {
        if (closed || accountId == null) {
            throw OutreachException.notFound("Sign in again.");
        }
        Slot existing = slots.get(accountId);
        if (existing != null) {
            return existing;
        }
        OutreachApp app = Accounts.OWNER_ID.equals(accountId) ? ownerApp() : guestApp(accounts.find(accountId)
                .orElseThrow(() -> OutreachException.notFound("That account no longer exists.")));
        Slot slot = new Slot(app);
        if (data == null) {
            app.startQueue();
        } else {
            app.useShared(Base64.getUrlEncoder().withoutPadding().encodeToString(data.derive("instance")));
            slot.saved = Json.write(Codec.encode(app.export()));
        }
        slots.put(accountId, slot);
        return slot;
    }

    private static String name(String accountId) {
        return "ws:" + accountId;
    }

    private static String fileName(String accountId, String resumeId) {
        return name(accountId) + ":resume:" + resumeId;
    }

    private static Set<String> uploaded(List<ResumeStore.Ref> resumes) {
        return resumes.stream()
                .map(ResumeStore.Ref::id)
                .filter(id -> !ResumeStore.BUNDLED.equals(id))
                .collect(Collectors.toSet());
    }

    private void refresh(String accountId, Slot slot) {
        synchronized (slot) {
            String latest = data.version(name(accountId));
            if (latest == null || latest.equals(slot.version)) {
                return;
            }
            SharedData.Item item = data.load(name(accountId));
            if (item == null) {
                return;
            }
            OutreachApp.Saved saved = Codec.decode(OutreachApp.Saved.class, item.data());
            slot.app.load(saved, resume -> data.file(fileName(accountId, resume)));
            slot.version = item.version();
            slot.files = uploaded(saved.resumes());
            slot.saved = Json.write(Codec.encode(slot.app.export()));
        }
    }

    private void save(String accountId, Slot slot) {
        synchronized (slot) {
            if (slot.dropped) {
                return;
            }
            OutreachApp.Saved now = slot.app.export();
            Object encoded = Codec.encode(now);
            String json = Json.write(encoded);
            if (json.equals(slot.saved)) {
                return;
            }
            Set<String> files = uploaded(now.resumes());
            try {
                // Contents first, so a saved list never names a file that is missing.
                for (String resume : files) {
                    if (!slot.files.contains(resume)) {
                        data.putFile(fileName(accountId, resume), slot.app.resumeContent(resume));
                    }
                }
                slot.version = data.save(name(accountId), encoded);
            } catch (OutreachException e) {
                // Start again from what the database really holds.
                slot.dropped = true;
                synchronized (this) {
                    slots.remove(accountId, slot);
                }
                throw e;
            }
            for (String gone : slot.files) {
                if (!files.contains(gone)) {
                    data.delete(fileName(accountId, gone));
                }
            }
            slot.files = files;
            slot.saved = json;
        }
    }

    // ------------------------------------------------------------------ sending without background threads

    /** Sends at most one waiting email; on a server with its own threads there is nothing to do. */
    public OutreachApi.Pulse step(String accountId) {
        if (data == null) {
            return api(accountId).pulse();
        }
        return locked(accountId, slot -> {
            OutreachApp app = slot.app;
            app.prepare();
            SendQueue.Job job = app.queue().take(app.clock().instant());
            if (job != null) {
                // Recorded first: if this copy stops midway, the email is not sent a second time.
                app.service().markSending(job.applicationId());
                save(accountId, slot);
                app.queue().deliver(job, app.clock());
                app.service().clearSending(job.applicationId());
            }
            return app.api().pulse();
        });
    }

    /** For a scheduled run: sends what is due, for every account, as far as the time allows. */
    public int runDue(Duration budget) {
        if (data == null) {
            return 0;
        }
        long end = System.nanoTime() + budget.toNanos();
        int steps = 0;
        for (String accountId : accounts.ids()) {
            try {
                while (steps < MAX_STEPS_PER_RUN && System.nanoTime() < end) {
                    long wait = read(accountId, app -> app.api().pulse().work()
                            ? 0 : app.queue().waitMillis(app.clock().instant()));
                    if (wait < 0 || wait > TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())) {
                        break;
                    }
                    if (wait == 0) {
                        step(accountId);
                        steps++;
                    } else {
                        Thread.sleep(wait);
                    }
                }
            } catch (OutreachException e) {
                System.getLogger(Workspaces.class.getName()).log(System.Logger.Level.WARNING,
                        "Scheduled run skipped an account: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return steps;
    }

    /**
     * Whether a call to the scheduled-run address should be acted on. With a secret, only its
     * holder may ask. Without one anyone may, so it is honoured at most once a minute.
     */
    public synchronized boolean scheduledRunAllowed(String secret, String authorization) {
        if (!Text.isBlank(secret)) {
            byte[] expected = ("Bearer " + secret.trim()).getBytes(StandardCharsets.UTF_8);
            return authorization != null
                    && MessageDigest.isEqual(expected, authorization.getBytes(StandardCharsets.UTF_8));
        }
        if (data == null) {
            return true;
        }
        long now = clock.millis();
        if (now - lastOpenRun < 60_000 || !data.claim("run-gate", 60)) {
            return false;
        }
        lastOpenRun = now;
        return true;
    }

    // ------------------------------------------------------------------ owner and guests

    private OutreachApp ownerApp() {
        OutreachApp app = new OutreachApp(owner.settings(), owner.resumeName(), owner.resume(), mail, owner.log(),
                clock, OutreachApp.Options.owner(accounts.ownerEmail(), ai));
        if (owner.ai() != null) {
            try {
                app.ai().update(owner.ai());
                app.ai().markStart();
            } catch (OutreachException e) {
                System.getLogger(Workspaces.class.getName()).log(System.Logger.Level.WARNING,
                        "AI settings were not loaded: " + e.getMessage());
            }
        }
        return app;
    }

    /** A blank workspace: nothing of the owner's is copied into it. */
    private OutreachApp guestApp(Accounts.Account account) {
        Settings settings = new Settings(
                true,
                new Settings.Smtp("smtp.gmail.com", 587, Settings.Security.STARTTLS, true, account.email(), ""),
                new Settings.Profile(account.name(), "", "", "", "", "", "", false),
                Settings.Rules.defaults(),
                null, null, null);
        return new OutreachApp(settings, null, null, guardedMail, new OutreachLogService("", clock), clock,
                new OutreachApp.Options(account.email(), DefaultTemplates.generic(), GUEST_APPLICATIONS,
                        GUEST_RESUMES, guardedMail::check, false, ai));
    }

    /** Discards a user's data and stops anything they had queued. */
    public void remove(String accountId) {
        Slot slot;
        synchronized (this) {
            slot = slots.remove(accountId);
        }
        if (data == null) {
            if (slot != null) {
                slot.app.close();
            }
            return;
        }
        data.locked(name(accountId), () -> {
            SharedData.Item item = data.load(name(accountId));
            if (item != null) {
                uploaded(Codec.decode(OutreachApp.Saved.class, item.data()).resumes())
                        .forEach(resume -> data.delete(fileName(accountId, resume)));
                data.delete(name(accountId));
            }
            return null;
        });
    }

    public void releaseScheduled() {
        List<Slot> current;
        synchronized (this) {
            current = new ArrayList<>(slots.values());
        }
        current.forEach(slot -> slot.app.releaseScheduled());
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        slots.values().forEach(slot -> slot.app.close());
        slots.clear();
    }
}
