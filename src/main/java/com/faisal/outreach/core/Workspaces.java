package com.faisal.outreach.core;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps one {@link OutreachApp} per user, created the first time they need it. A request can only
 * ever reach the workspace of the account id the server itself took from the session.
 */
public final class Workspaces implements AutoCloseable {

    /** What only the server owner starts with: the configured mail login, resume, log and AI key. */
    public record Owner(Settings settings, String resumeName, byte[] resume, OutreachLogService log,
                        Requests.AiChange ai) {

        public Owner(Settings settings, String resumeName, byte[] resume, OutreachLogService log) {
            this(settings, resumeName, resume, log, null);
        }
    }

    private static final int GUEST_APPLICATIONS = 500;
    private static final int GUEST_RESUMES = 3;

    private final Accounts accounts;
    private final Owner owner;
    private final MailGateway mail;
    private final SmtpGuard guardedMail;
    private final Clock clock;
    private final AiTransport ai;
    private final Map<String, OutreachApp> apps = new HashMap<>();
    private ScheduledExecutorService scheduler;
    private boolean closed;

    public Workspaces(Accounts accounts, Owner owner, MailGateway mail, SmtpGuard.Resolver resolver, Clock clock) {
        this(accounts, owner, mail, resolver, clock, AiTransport.http());
    }

    public Workspaces(Accounts accounts, Owner owner, MailGateway mail, SmtpGuard.Resolver resolver, Clock clock,
                      AiTransport ai) {
        this.ai = ai;
        this.accounts = accounts;
        this.owner = owner;
        this.mail = mail;
        this.guardedMail = new SmtpGuard(mail, resolver);
        this.clock = clock;
    }

    public synchronized Workspaces start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "outreach-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::releaseScheduled, 2, 5, TimeUnit.SECONDS);
        return this;
    }

    public OutreachApi api(String accountId) {
        return app(accountId).api();
    }

    public AiService ai(String accountId) {
        return app(accountId).ai();
    }

    private synchronized OutreachApp app(String accountId) {
        if (closed || accountId == null) {
            throw OutreachException.notFound("Sign in again.");
        }
        OutreachApp existing = apps.get(accountId);
        if (existing != null) {
            return existing;
        }
        OutreachApp app = Accounts.OWNER_ID.equals(accountId) ? ownerApp() : guestApp(accounts.find(accountId)
                .orElseThrow(() -> OutreachException.notFound("That account no longer exists.")));
        app.startQueue();
        apps.put(accountId, app);
        return app;
    }

    private OutreachApp ownerApp() {
        OutreachApp app = new OutreachApp(owner.settings(), owner.resumeName(), owner.resume(), mail, owner.log(),
                clock, OutreachApp.Options.owner(accounts.ownerEmail(), ai));
        if (owner.ai() != null) {
            try {
                app.ai().update(owner.ai());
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
    public synchronized void remove(String accountId) {
        OutreachApp app = apps.remove(accountId);
        if (app != null) {
            app.close();
        }
    }

    public void releaseScheduled() {
        List<OutreachApp> current;
        synchronized (this) {
            current = new ArrayList<>(apps.values());
        }
        current.forEach(OutreachApp::releaseScheduled);
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        apps.values().forEach(OutreachApp::close);
        apps.clear();
    }
}
