package com.faisal.outreach.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

/** Rules that protect users: who gets mail, who may get in, and who can see what. */
class OutreachCoreTest {

    // ------------------------------------------------------------------ preview and live sending

    @Test
    void previewModeSendsNothing() {
        try (Fixture f = new Fixture(true)) {
            OutreachApi.ActionResult result = f.api.submit(compose("priya@acme.com"));

            assertEquals(OutreachService.Outcome.PREVIEW, result.outcome());
            assertEquals(OutreachStatus.DRY_RUN, result.application().application().status);
            assertEquals(0, f.mail.sent.size());
        }
    }

    @Test
    void liveSendRecordsContentAndFollowUpDate() {
        try (Fixture f = new Fixture(false)) {
            JobApplication a = f.api.submit(compose("priya@acme.com")).application().application();

            assertEquals(OutreachStatus.SENT, a.status);
            assertEquals("<id-1@test>", a.messageId);
            assertEquals(f.clock.instant().plus(Duration.ofDays(5)), a.followUpAt);
            assertTrue(f.mail.sent.get(0).body().startsWith("Hi Priya Sharma,"));
            assertEquals("priya@acme.com", f.mail.sent.get(0).to());
        }
    }

    @Test
    void originalEndpointReportsCompanyAndEmailInTheRightFields() {
        try (Fixture f = new Fixture(true)) {
            OutreachApi.LegacyResult r = f.api.legacySend("Priya Sharma", "priya@acme.com", "Acme");

            assertEquals("Acme", r.companyName());
            assertEquals("priya@acme.com", r.recruiterEmail());
        }
    }

    // ------------------------------------------------------------------ follow-ups

    @Test
    void followUpRepliesInTheSameThread() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");
            f.clock.advance(Duration.ofDays(6));
            assertTrue(f.api.application(id).due());

            f.api.followUp(id, followUp());

            MailGateway.Mail first = f.mail.sent.get(0);
            MailGateway.Mail second = f.mail.sent.get(1);
            assertEquals("Re: " + first.subject(), second.subject());
            assertEquals("<id-1@test>", second.inReplyTo());
            assertEquals(1, f.api.application(id).application().followUpCount);
        }
    }

    @Test
    void previewingAFollowUpKeepsTheApplicationSent() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");
            f.dryRun(true);

            f.api.followUp(id, followUp());

            assertEquals(OutreachStatus.SENT, f.api.application(id).application().status);
            assertEquals(1, f.mail.sent.size());
        }
    }

    @Test
    void retryAfterAFailedFollowUpSendsTheFollowUpNotTheApplication() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");
            f.mail.fail = true;
            f.api.followUp(id, followUp());
            assertEquals(OutreachStatus.FAILED, f.api.application(id).application().status);

            f.mail.fail = false;
            f.api.retry(id);

            assertTrue(f.mail.sent.get(1).body().contains("follow up on my previous email"));
        }
    }

    @Test
    void repliedRecruiterGetsNoScheduledFollowUp() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");
            Instant later = f.clock.instant().plus(Duration.ofDays(1));
            f.api.followUp(id, new Requests.FollowUp(null, null, null, later, false));

            f.api.stage(id, new Requests.Stage(PipelineStage.REPLIED));
            f.clock.advance(Duration.ofDays(2));
            f.app.releaseScheduled();

            assertNull(f.api.application(id).application().pendingAction);
            assertEquals(1, f.mail.sent.size());
        }
    }

    @Test
    void extraFollowUpsNeedConfirmation() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");
            f.api.followUp(id, followUp());
            f.api.followUp(id, followUp());

            OutreachException e = assertThrows(OutreachException.class, () -> f.api.followUp(id, followUp()));

            assertEquals(OutreachException.Kind.LIMIT, e.kind());
        }
    }

    // ------------------------------------------------------------------ protection against mistakes

    @Test
    void sameAddressTwiceNeedsConfirmation() {
        try (Fixture f = new Fixture(false)) {
            f.send("priya@acme.com");

            OutreachException e = assertThrows(OutreachException.class,
                    () -> f.api.submit(compose("PRIYA@acme.com")));

            assertEquals(OutreachException.Kind.DUPLICATE, e.kind());
            assertEquals(1, f.mail.sent.size());
        }
    }

    @Test
    void doNotContactBlocksEvenAConfirmedSend() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");
            f.api.details(id, new Requests.Details(null, null, null, null, null, null, true));

            assertThrows(OutreachException.class, () -> f.api.send(id, new Requests.Send(true, null)));
            assertThrows(OutreachException.class, () -> f.api.followUp(id, followUp()));
            assertEquals(1, f.mail.sent.size());
        }
    }

    @Test
    void sendingAgainNeedsConfirmation() {
        try (Fixture f = new Fixture(false)) {
            String id = f.send("priya@acme.com");

            assertThrows(OutreachException.class, () -> f.api.send(id, new Requests.Send(false, null)));
            f.api.send(id, new Requests.Send(true, null));

            assertEquals(2, f.mail.sent.size());
        }
    }

    @Test
    void misspelledPlaceholderStopsTheSend() {
        try (Fixture f = new Fixture(false)) {
            Requests.Compose c = new Requests.Compose("Priya", "priya@acme.com", "Acme", "", "", null, null,
                    null, "Hi {{compnay}}", "send", null, null, false);

            OutreachException e = assertThrows(OutreachException.class, () -> f.api.submit(c));

            assertTrue(e.getMessage().contains("compnay"));
            assertEquals(0, f.mail.sent.size());
        }
    }

    @Test
    void emptySignatureLinesAreRemoved() {
        TemplateRenderer.Rendered r = new TemplateRenderer().render("S",
                "Regards,\n{{name}}\n{{phone}}\n{{title|Engineer}}",
                java.util.Map.of("name", "Faisal", "phone", "", "title", ""));

        assertEquals("Regards,\nFaisal\nEngineer", r.body());
        assertTrue(r.problems().isEmpty());
    }

    @Test
    void bracesInsideAValueAreNotAProblem() {
        TemplateRenderer.Rendered r = new TemplateRenderer().render("S", "At {{company}}",
                java.util.Map.of("company", "Curly {{Co}}"));

        assertTrue(r.problems().isEmpty());
    }

    @Test
    void dailyLimitIsEnforced() {
        try (Fixture f = new Fixture(false)) {
            f.api.updateSettings(change(null, new Requests.Rules(null, null, 1, null, null)));
            f.send("one@acme.com");

            OutreachException e = assertThrows(OutreachException.class,
                    () -> f.api.submit(compose("two@acme.com")));

            assertEquals(OutreachException.Kind.LIMIT, e.kind());
            assertEquals(1, f.mail.sent.size());
        }
    }

    @Test
    void twoSendsAtOnceDeliverOnlyOneEmail() throws Exception {
        try (Fixture f = new Fixture(false)) {
            String id = f.api.submit(draft("priya@acme.com")).application().application().id;
            f.mail.delayMillis = 300;

            Thread other = new Thread(() -> f.api.send(id, new Requests.Send(false, null)));
            other.start();
            Thread.sleep(80);
            assertThrows(OutreachException.class, () -> f.api.send(id, new Requests.Send(false, null)));
            other.join();

            assertEquals(1, f.mail.sent.size());
        }
    }

    // ------------------------------------------------------------------ scheduling and bulk

    @Test
    void scheduledEmailGoesOutWhenItsTimeComes() {
        try (Fixture f = new Fixture(false)) {
            Instant later = f.clock.instant().plus(Duration.ofHours(3));
            String id = f.api.submit(new Requests.Compose("Priya Sharma", "priya@acme.com", "Acme", "", "", null,
                    null, null, null, "schedule", later, null, false)).application().application().id;

            f.app.releaseScheduled();
            assertEquals(0, f.mail.sent.size());

            f.clock.advance(Duration.ofHours(4));
            f.app.releaseScheduled();
            f.await(() -> f.mail.sent.size() == 1);
            f.await(() -> f.api.application(id).application().status == OutreachStatus.SENT);
        }
    }

    @Test
    void bulkSkipsRepeatsAndBadRows() {
        try (Fixture f = new Fixture(true)) {
            Requests.Bulk bulk = new Requests.Bulk(List.of(
                    new Requests.BulkRow("A One", "a@x.com", "X", ""),
                    new Requests.BulkRow("A Again", "A@x.com", "X", ""),
                    new Requests.BulkRow("Bad", "not-an-email", "Y", "")), null, null, false);

            OutreachApi.BulkCheck check = f.api.bulkCheck(bulk);
            f.api.bulkStart(bulk);
            f.await(() -> !f.api.pulse().queue().running());

            assertEquals(1, check.ready());
            assertEquals(2, check.invalid());
            assertEquals(1, f.api.state().applications().size());
        }
    }

    // ------------------------------------------------------------------ settings, backup, access

    @Test
    void savedPasswordIsDroppedWhenTheServerChanges() {
        Settings.Smtp old = new Settings.Smtp("smtp.gmail.com", 587, Settings.Security.STARTTLS, true,
                "me@gmail.com", "secret");

        Settings.Smtp same = OutreachApi.mergeSmtp(old,
                new Requests.Smtp(null, null, null, null, null, ""));
        Settings.Smtp moved = OutreachApi.mergeSmtp(old,
                new Requests.Smtp("smtp.elsewhere.example", null, null, null, null, ""));

        assertEquals("secret", same.password());
        assertEquals("", moved.password());
        assertFalse(old.toString().contains("secret"));
    }

    @Test
    void restoreBringsDataBackWithoutSendingOrLeakingThePassword() {
        try (Fixture before = new Fixture(false); Fixture after = new Fixture(true)) {
            String sent = before.send("priya@acme.com");
            Instant later = before.clock.instant().plus(Duration.ofHours(1));
            before.api.submit(new Requests.Compose("Ravi", "ravi@beta.com", "Beta", "", "", null, null, null,
                    null, "schedule", later, null, false));

            BackupService.Data data = before.api.backup(true);
            assertNull(data.settings().smtp().password());

            BackupService.Report report = after.api.restore(data);

            assertEquals(2, report.applications());
            assertEquals(OutreachStatus.SENT, after.api.application(sent).application().status);
            assertTrue(after.api.state().applications().stream()
                    .allMatch(v -> v.application().pendingAction == null));
            assertTrue(after.api.state().dryRun());
            after.app.releaseScheduled();
            assertEquals(0, after.mail.sent.size());
        }
    }

    @Test
    void exportedCsvCannotRunSpreadsheetFormulas() {
        assertEquals("\"'=1+1\"", Csv.cell("=1+1"));
    }

    @Test
    void resumeMustBeAPdf() {
        try (Fixture f = new Fixture(true)) {
            assertThrows(OutreachException.class,
                    () -> f.api.uploadResume("cv.pdf", "hello world".getBytes(StandardCharsets.UTF_8)));
        }
    }

    // ------------------------------------------------------------------ who gets in

    @Test
    void everythingButThePageNeedsASignedInUser() {
        AccessPolicy policy = new AccessPolicy("", Clock.systemUTC());

        assertTrue(policy.check(request("/", "GET", null, null, null, null)).allowed());
        assertEquals(401, policy.check(request("/api/state", "GET", null, null, null, null)).status());
        assertEquals(401, policy.check(request("/swagger-ui.html", "GET", null, null, null, null)).status());
        assertEquals(401, policy.check(request("/api/auth/password", "POST", null, null, "web", null)).status());
        assertTrue(policy.check(request("/api/auth/register", "POST", null, null, "web", null)).allowed());
        assertTrue(policy.check(request("/api/state", "GET", "a@x.io", null, null, null)).allowed());
    }

    @Test
    void writesNeedTheAppHeaderAndTheSameAccount() {
        AccessPolicy policy = new AccessPolicy("", Clock.systemUTC());

        assertEquals(403, policy.check(request("/api/compose/send", "POST", "a@x.io", null, null, null)).status());
        assertTrue(policy.check(request("/api/compose/send", "POST", "a@x.io", null, "web", null)).allowed());
        // A tab left open after someone else signed in must not act on their data.
        assertEquals(401, policy.check(request("/api/compose/send", "POST", "b@x.io", "a@x.io", "web", null))
                .status());
    }

    @Test
    void originalEndpointActsAsOwnerOnlyWithThePasswordOrFromThisComputer() {
        AccessPolicy open = new AccessPolicy("", Clock.systemUTC());
        AccessPolicy locked = new AccessPolicy("s3cret-pass", Clock.systemUTC());

        assertTrue(open.check(script("127.0.0.1", "localhost:6041", false, null)).asOwner());
        assertEquals(401, open.check(script("10.0.0.7", "localhost:6041", false, null)).status());
        assertEquals(401, open.check(script("127.0.0.1", "evil.example", false, null)).status());
        assertEquals(401, open.check(script("127.0.0.1", "localhost:6041", true, null)).status());
        assertEquals(401, locked.check(script("127.0.0.1", "localhost:6041", false, null)).status());
        assertTrue(locked.check(script("10.0.0.7", "host", false, "s3cret-pass")).asOwner());
    }

    @Test
    void oversizedRequestsAreRefused() {
        AccessPolicy policy = new AccessPolicy("", Clock.systemUTC());
        AccessPolicy.Request big = new AccessPolicy.Request("/api/auth/register", "POST", "10.0.0.7", "host",
                false, null, null, null, "web", "application/json", 50_000_000, false);

        assertEquals(413, policy.check(big).status());
    }

    @Test
    void repeatedWrongAppPasswordsAreLockedOut() {
        AccessPolicy policy = new AccessPolicy("s3cret-pass", Clock.systemUTC());
        for (int i = 0; i < 5; i++) {
            assertFalse(policy.tryPassword("nope"));
        }

        assertThrows(OutreachException.class, () -> policy.tryPassword("s3cret-pass"));
    }

    // ------------------------------------------------------------------ accounts

    @Test
    void signUpThenSignIn() {
        Accounts accounts = accounts(null, "", "", true, 10);
        accounts.register("Asha", "Asha@Example.com", "long-enough-1", null, false);

        assertTrue(accounts.login("asha@example.com", "long-enough-1").isPresent());
        assertFalse(accounts.login("asha@example.com", "wrong-password").isPresent());
        assertFalse(accounts.login("nobody@example.com", "long-enough-1").isPresent());
        assertThrows(OutreachException.class,
                () -> accounts.register("Other", "ASHA@example.com", "long-enough-2", null, false));
        assertThrows(OutreachException.class,
                () -> accounts.register("Short", "s@example.com", "1234567", null, false));
    }

    @Test
    void nobodyElseCanTakeTheOwnersPlace() {
        Accounts open = accounts(null, "", "", true, 10);
        assertThrows(OutreachException.class,
                () -> open.register("Mallory", OWNER_EMAIL, "long-enough-1", null, false));
        assertTrue(open.register("Faisal", OWNER_EMAIL, "long-enough-1", null, true).owner());

        Accounts managed = accounts(null, "app-password-1", "", true, 10);
        Accounts.Account owner = managed.login(OWNER_EMAIL, "app-password-1").orElseThrow();
        assertEquals(Accounts.OWNER_ID, owner.id());
        assertThrows(OutreachException.class,
                () -> managed.register("Mallory", OWNER_EMAIL, "long-enough-1", null, true));
        assertThrows(OutreachException.class, () -> managed.delete(owner.id(), "app-password-1"));
        assertThrows(OutreachException.class,
                () -> managed.changePassword(owner.id(), "app-password-1", "another-password"));
    }

    @Test
    void signUpCanBeInviteOnlyClosedOrFull() {
        Accounts invited = accounts(null, "", "join-us", true, 10);
        assertThrows(OutreachException.class,
                () -> invited.register("A", "a@x.io", "long-enough-1", "guess", false));
        assertFalse(invited.register("A", "a@x.io", "long-enough-1", "join-us", false).owner());

        Accounts closed = accounts(null, "", "", false, 10);
        assertThrows(OutreachException.class,
                () -> closed.register("A", "a@x.io", "long-enough-1", null, false));

        Accounts full = accounts(null, "", "", true, 1);
        full.register("A", "a@x.io", "long-enough-1", null, false);
        assertThrows(OutreachException.class,
                () -> full.register("B", "b@x.io", "long-enough-1", null, false));
    }

    @Test
    void guessingOnePasswordLocksOnlyThatAccount() {
        Accounts accounts = accounts(null, "", "", true, 10);
        accounts.register("A", "a@x.io", "long-enough-1", null, false);
        accounts.register("B", "b@x.io", "long-enough-1", null, false);
        for (int i = 0; i < 5; i++) {
            accounts.login("a@x.io", "nope-nope");
        }

        assertThrows(OutreachException.class, () -> accounts.login("a@x.io", "long-enough-1"));
        assertTrue(accounts.login("b@x.io", "long-enough-1").isPresent());
    }

    @Test
    void changingThePasswordEndsOldSessions() {
        Accounts accounts = accounts(null, "", "", true, 10);
        Accounts.Account before = accounts.register("A", "a@x.io", "long-enough-1", null, false);

        Accounts.Account after = accounts.changePassword(before.id(), "long-enough-1", "brand-new-pass");

        assertFalse(accounts.session(before.id(), before.stamp()).isPresent());
        assertTrue(accounts.session(after.id(), after.stamp()).isPresent());
        assertTrue(accounts.login("a@x.io", "brand-new-pass").isPresent());
    }

    @Test
    void accountsSurviveARestartWithoutStoringPasswords() throws Exception {
        Path dir = Files.createTempDirectory("accounts");
        Path file = dir.resolve("users.tsv");
        Accounts first = accounts(file, "app-password-1", "", true, 10);
        String id = first.register("Ren\u00e9 \t Tab", "a@x.io", "long-enough-1", null, false).id();

        Accounts second = accounts(file, "app-password-1", "", true, 10);

        assertEquals(id, second.login("a@x.io", "long-enough-1").orElseThrow().id());
        String saved = Files.readString(file);
        assertFalse(saved.contains("long-enough-1"));
        assertFalse(saved.contains("app-password-1"));
        assertFalse(saved.contains(OWNER_EMAIL));
        Files.delete(file);
        Files.delete(dir);
    }

    // ------------------------------------------------------------------ separate workspaces

    @Test
    void aNewUserGetsNothingThatBelongsToTheOwner() {
        try (Server server = new Server()) {
            OutreachApi.State guest = server.signUp("asha@x.io").state();

            assertTrue(guest.resumes().isEmpty());
            assertTrue(guest.applications().isEmpty());
            assertEquals("asha@x.io", guest.account());
            assertEquals("asha@x.io", guest.settings().smtp().username());
            assertFalse(guest.settings().smtp().passwordSet());
            assertFalse(guest.smtpReady());
            assertEquals("Asha", guest.settings().profile().name());
            for (EmailTemplate t : guest.templates()) {
                assertFalse(t.body().contains("ICICI"));
                assertFalse(t.subject().contains("Java"));
                assertFalse(t.body().contains("3.5"));
            }
            OutreachApi.State owner = server.workspaces.api(Accounts.OWNER_ID).state();
            assertTrue(owner.settings().smtp().passwordSet());
            assertEquals(1, owner.resumes().size());
        }
    }

    @Test
    void usersCannotSeeOrTouchEachOthersData() {
        try (Server server = new Server()) {
            OutreachApi asha = server.signUp("asha@x.io");
            OutreachApi ben = server.signUp("ben@x.io");
            asha.uploadResume("asha.pdf", "%PDF-1.4 asha".getBytes(StandardCharsets.US_ASCII));
            String id = asha.submit(compose("priya@acme.com")).application().application().id;
            String resumeId = asha.state().resumes().get(0).id();

            assertTrue(ben.state().applications().isEmpty());
            assertTrue(ben.state().resumes().isEmpty());
            assertThrows(OutreachException.class, () -> ben.application(id));
            assertThrows(OutreachException.class, () -> ben.delete(id));
            assertThrows(OutreachException.class, () -> ben.resume(resumeId));
            assertFalse(ben.exportCsv().contains("priya@acme.com"));
            assertTrue(ben.backup(true).applications().isEmpty());
            assertEquals(1, asha.state().applications().size());
        }
    }

    @Test
    void deletingAWorkspaceDiscardsItsData() {
        try (Server server = new Server()) {
            Accounts.Account a = server.accounts.register("Asha", "asha@x.io", "long-enough-1", null, false);
            server.workspaces.api(a.id()).createTemplate(
                    new Requests.Template("Mine", TemplateKind.APPLICATION, "s", "b"));

            server.accounts.delete(a.id(), "long-enough-1");
            server.workspaces.remove(a.id());

            assertThrows(OutreachException.class, () -> server.workspaces.api(a.id()));
        }
    }

    @Test
    void otherUsersCannotPointTheServerAtItsOwnNetwork() throws Exception {
        for (String inside : new String[]{"127.0.0.1", "10.1.2.3", "192.168.0.5", "172.16.0.1",
                "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1"}) {
            assertFalse(SmtpGuard.isPublic(InetAddress.getByName(inside)));
        }
        assertTrue(SmtpGuard.isPublic(InetAddress.getByName("93.184.216.34")));

        try (Server server = new Server()) {
            OutreachApi guest = server.signUp("asha@x.io");
            assertThrows(OutreachException.class, () -> guest.updateSettings(smtp("internal.corp", 587)));
            assertThrows(OutreachException.class, () -> guest.updateSettings(smtp("smtp.example.com", 22)));
            guest.updateSettings(smtp("smtp.example.com", 465));
            // The person who runs the server may use whatever they configured.
            server.workspaces.api(Accounts.OWNER_ID).updateSettings(smtp("internal.corp", 587));
        }
    }

    // ------------------------------------------------------------------ helpers

    private static final String OWNER_EMAIL = "owner@example.com";

    private static AccessPolicy.Request request(String path, String method, String account, String claimed,
                                                String client, String password) {
        return new AccessPolicy.Request(path, method, "10.0.0.7", "host", false, account, claimed, password,
                client, "application/json", 100, false);
    }

    private static AccessPolicy.Request script(String address, String host, boolean forwarded, String password) {
        return new AccessPolicy.Request("/api/outreach/send", "POST", address, host, forwarded, null, null,
                password, null, "application/json", 100, false);
    }

    private static Accounts accounts(Path file, String appPassword, String code, boolean open, int max) {
        return new Accounts(file, new Accounts.Policy(OWNER_EMAIL, appPassword, code, open, max, 1000),
                Clock.systemUTC());
    }

    private static Requests.SettingsChange smtp(String host, int port) {
        return new Requests.SettingsChange(null,
                new Requests.Smtp(host, port, Settings.Security.STARTTLS, true, "me@x.io", "app-password"),
                null, null, null, null, null);
    }

    // ------------------------------------------------------------------ AI assistant

    @Test
    void jsonSurvivesARoundTrip() {
        Object read = Json.read("{\"a\":[1,true,null,\"q\\\"\\n\\u00e9\"],\"b\":{}}");
        assertEquals("q\"\n\u00e9", Json.path(read, "a", 3));
        assertEquals(read, Json.read(Json.write(read)));
        assertNull(Json.path(read, "a", 9));
        assertThrows(IllegalArgumentException.class, () -> Json.read("{\"a\":}"));
        assertThrows(IllegalArgumentException.class, () -> Json.read("[".repeat(10000)));
    }

    @Test
    void anAiKeyIsOnlyEverSentToTheProviderItWasTypedFor() {
        FakeAi ai = new FakeAi();
        try (Assistant a = new Assistant(ai, true)) {
            a.ai.update(new Requests.AiChange("ANTHROPIC", "sk-first", null, null));
            a.ai.update(new Requests.AiChange("GEMINI", null, null, null));

            assertFalse(a.ai.view().keySet());
            assertFalse(a.ai.view().ready());
            assertThrows(OutreachException.class, () -> a.ai.chat(ask("Hello")));
            assertEquals(0, ai.urls.size());
        }
    }

    @Test
    void theKeyNeverComesBackAndIsNotInTheBackup() {
        try (Assistant a = new Assistant(new FakeAi(), true)) {
            a.ai.update(new Requests.AiChange("GROQ", "gsk-secret-123", null, null));

            assertTrue(a.ai.view().ready());
            assertFalse(a.ai.view().toString().contains("gsk-secret-123"));
            assertFalse(a.fixture.api.backup(false).toString().contains("gsk-secret-123"));
        }
    }

    @Test
    void chatSpeaksEachProvidersFormat() {
        FakeAi ai = new FakeAi();
        try (Assistant a = new Assistant(ai, true)) {
            a.ai.update(new Requests.AiChange("ANTHROPIC", "sk-a", null, null));
            assertEquals("Hello from Claude", a.ai.chat(ask("Hi")));
            assertTrue(ai.urls.get(0).equals("https://api.anthropic.com/v1/messages"));
            assertEquals("sk-a", ai.headers.get(0).get("x-api-key"));

            a.ai.update(new Requests.AiChange("GEMINI", "g-key", null, null));
            assertEquals("Hello from the other side", a.ai.chat(ask("Hi")));
            assertEquals("Bearer g-key", ai.headers.get(1).get("Authorization"));
            assertEquals("system", Json.path(Json.read(ai.bodies.get(1)), "messages", 0, "role"));
        }
    }

    @Test
    void theAssistantSeesApplicationsOnlyWhenAllowedAndNeverTheirAddresses() {
        FakeAi ai = new FakeAi();
        try (Assistant a = new Assistant(ai, true)) {
            a.fixture.send("priya@acme.com");
            a.ai.update(new Requests.AiChange("GEMINI", "g-key", null, null));

            a.ai.chat(ask("Who do I follow up with?"));
            assertFalse(ai.bodies.get(0).contains("<applications total"));

            a.ai.chat(new Requests.Chat(List.of(new Requests.Turn("user", "Who?")), true));
            assertTrue(ai.bodies.get(1).contains("<applications total"));
            assertTrue(ai.bodies.get(1).contains("recruiter Priya"));
            assertFalse(ai.bodies.get(1).contains("priya@acme.com"));
        }
    }

    @Test
    void aLongChatDropsItsOldestTurns() {
        FakeAi ai = new FakeAi();
        try (Assistant a = new Assistant(ai, true)) {
            a.ai.update(new Requests.AiChange("GROQ", "gsk-key", null, null));
            List<Requests.Turn> turns = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                turns.add(new Requests.Turn("user", "question-" + i + " " + "x".repeat(3900)));
                turns.add(new Requests.Turn("assistant", "answer-" + i + " " + "y".repeat(3900)));
            }
            turns.add(new Requests.Turn("user", "latest question"));

            a.ai.chat(new Requests.Chat(turns, false));

            String sent = ai.bodies.get(0);
            assertTrue(sent.contains("latest question"));
            assertTrue(sent.contains("question-4"));
            assertFalse(sent.contains("question-2"));
            assertFalse(sent.contains("answer-3"));  // what is left still opens with the person
        }
    }

    @Test
    void aWrittenDraftIsSplitIntoSubjectAndBody() {
        Requests.AiWrite request = new Requests.AiWrite(false, "Priya", "Acme", "Backend Engineer", null, null, null, null);
        AiService.Draft draft = AiService.parseDraft("```\n**Subject:** Java engineer for Acme\n\nHi Priya,\nHello.\n```", request);
        assertEquals("Java engineer for Acme", draft.subject());
        assertEquals("Hi Priya,\nHello.", draft.body());

        AiService.Draft without = AiService.parseDraft("Hi Priya,", request);
        assertEquals("Application for Backend Engineer", without.subject());
    }

    @Test
    void providerFailuresAreExplainedWithoutLeakingTheKey() {
        FakeAi ai = new FakeAi();
        try (Assistant a = new Assistant(ai, true)) {
            a.ai.update(new Requests.AiChange("GROQ", "gsk-secret-123", null, null));
            ai.status = 401;
            OutreachException rejected = assertThrows(OutreachException.class, () -> a.ai.chat(ask("Hi")));
            assertEquals(OutreachException.Kind.INVALID, rejected.kind());

            ai.status = 400;
            ai.error = "bad key gsk-secret-123 here";
            OutreachException echoed = assertThrows(OutreachException.class, () -> a.ai.chat(ask("Hi")));
            assertFalse(echoed.getMessage().contains("gsk-secret-123"));

            ai.status = 429;
            assertEquals(OutreachException.Kind.LIMIT,
                    assertThrows(OutreachException.class, () -> a.ai.chat(ask("Hi"))).kind());
        }
    }

    @Test
    void onlyTheOwnerCanUseALocalModel() {
        try (Assistant guest = new Assistant(new FakeAi(), false)) {
            assertFalse(guest.ai.view().providers().stream().anyMatch(p -> p.id().equals("OLLAMA")));
            assertThrows(OutreachException.class,
                    () -> guest.ai.update(new Requests.AiChange("OLLAMA", null, "llama3", null)));
        }
    }

    @Test
    void theModelListHidesModelsThatCannotWrite() {
        try (Assistant a = new Assistant(new FakeAi(), true)) {
            a.ai.update(new Requests.AiChange("GEMINI", "g-key", null, null));
            assertEquals(List.of("gemini-x-flash"), a.ai.models());
        }
    }

    private static Requests.Chat ask(String text) {
        return new Requests.Chat(List.of(new Requests.Turn("user", text)), false);
    }

    /** Answers like the providers do, without any network. */
    private static final class FakeAi implements AiTransport {
        final List<String> urls = new ArrayList<>();
        final List<java.util.Map<String, String>> headers = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();
        int status = 200;
        String error = "no";

        @Override
        public Reply call(String url, java.util.Map<String, String> sent, String body) {
            urls.add(url);
            headers.add(sent);
            bodies.add(body);
            if (status != 200) {
                return new Reply(status, "{\"error\":{\"message\":\"" + error + "\"}}");
            }
            if (url.endsWith("/models")) {
                return new Reply(200, "{\"data\":[{\"id\":\"models/gemini-x-flash\"},{\"id\":\"models/text-embedding-9\"}]}");
            }
            if (url.endsWith("/messages")) {
                return new Reply(200, "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"\"},"
                        + "{\"type\":\"text\",\"text\":\"Hello from Claude\"}]}");
            }
            return new Reply(200, "{\"choices\":[{\"message\":{\"content\":\"Hello from the other side\"}}]}");
        }
    }

    /** A workspace whose AI calls go to the fake. */
    private static final class Assistant implements AutoCloseable {
        final Fixture fixture = new Fixture(false);
        final AiService ai;

        Assistant(AiTransport transport, boolean owner) {
            ai = fixture.app.newAssistant(transport, owner);
        }

        @Override
        public void close() {
            fixture.close();
        }
    }

    /** Accounts and workspaces wired as the web layer wires them. */
    private static final class Server implements AutoCloseable {
        final Accounts accounts = accounts(null, "", "", true, 10);
        final Workspaces workspaces;

        Server() {
            Clock clock = Clock.systemUTC();
            Settings owner = new Settings(true,
                    new Settings.Smtp("smtp.example.com", 587, Settings.Security.STARTTLS, true,
                            OWNER_EMAIL, "owner-app-password"),
                    new Settings.Profile("Faisal Ali", "Java Backend Engineer", "", "", "", "", "", false),
                    Settings.Rules.defaults(), null, null, null);
            SmtpGuard.Resolver resolver = host -> new InetAddress[]{InetAddress.getByName(
                    host.equals("internal.corp") ? "10.0.0.9" : "93.184.216.34")};
            workspaces = new Workspaces(accounts, new Workspaces.Owner(owner, "cv.pdf",
                    "%PDF-1.4 owner".getBytes(StandardCharsets.US_ASCII), new OutreachLogService("", clock)),
                    new FakeMail(), resolver, clock);
        }

        OutreachApi signUp(String email) {
            String name = email.substring(0, 1).toUpperCase() + email.substring(1, email.indexOf('@'));
            return workspaces.api(accounts.register(name, email, "long-enough-1", null, false).id());
        }

        @Override
        public void close() {
            workspaces.close();
        }
    }

    private static Requests.Compose compose(String email) {
        return new Requests.Compose("Priya Sharma", email, "Acme", "", "", null, null, null, null,
                "send", null, null, false);
    }

    private static Requests.Compose draft(String email) {
        return new Requests.Compose("Priya Sharma", email, "Acme", "", "", null, null, null, null,
                "draft", null, null, false);
    }

    private static Requests.FollowUp followUp() {
        return new Requests.FollowUp(null, null, null, null, false);
    }

    private static Requests.SettingsChange change(Boolean dryRun, Requests.Rules rules) {
        return new Requests.SettingsChange(dryRun, null, null, rules, null, null, null);
    }

    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-03-02T04:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private static final class FakeMail implements MailGateway {
        final List<Mail> sent = new ArrayList<>();
        volatile boolean fail;
        volatile long delayMillis;

        @Override
        public String send(Settings.Smtp smtp, Mail mail) throws Exception {
            Thread.sleep(delayMillis);
            if (fail) {
                throw new java.net.ConnectException("refused");
            }
            synchronized (sent) {
                sent.add(mail);
                return "<id-" + sent.size() + "@test>";
            }
        }

        @Override
        public void testConnection(Settings.Smtp smtp) {
        }
    }

    private static final class Fixture implements AutoCloseable {
        final TestClock clock = new TestClock();
        final FakeMail mail = new FakeMail();
        final OutreachApp app;
        final OutreachApi api;

        Fixture(boolean dryRun) {
            Settings settings = new Settings(dryRun,
                    new Settings.Smtp("smtp.example.com", 587, Settings.Security.STARTTLS, true,
                            "me@example.com", "app-password"),
                    new Settings.Profile("Faisal Ali", "Java Backend Engineer", "", "", "", "", "", false),
                    Settings.Rules.defaults(), null, null, null);
            app = new OutreachApp(settings, "cv.pdf", "%PDF-1.4 test".getBytes(StandardCharsets.US_ASCII),
                    mail, new OutreachLogService("", clock), clock).start();
            api = app.api();
        }

        String send(String email) {
            JobApplication a = api.submit(compose(email)).application().application();
            assertNotNull(a.firstSentAt);
            return a.id;
        }

        void dryRun(boolean value) {
            api.updateSettings(change(value, null));
        }

        void await(BooleanSupplier condition) {
            long end = System.currentTimeMillis() + 5000;
            while (!condition.getAsBoolean()) {
                assertTrue(System.currentTimeMillis() < end);
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        }

        @Override
        public void close() {
            app.close();
        }
    }
}
