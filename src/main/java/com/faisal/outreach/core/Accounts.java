package com.faisal.outreach.core;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Who can sign in. The list (names, emails and password hashes) is kept in the shared database
 * when there is one, and otherwise in a small file, so that a restart does not lock everyone out.
 *
 * <p>The server's own mail login, resume and wording belong to one account, the owner. Nobody
 * else can take that place: with {@code APP_PASSWORD} set the owner account exists from the start,
 * and without it the owner's address can only be registered from the server computer.
 */
public final class Accounts {

    /** Fixed, so the owner's workspace exists even before anyone has signed up. */
    public static final String OWNER_ID = "owner";
    public static final int MIN_PASSWORD = 8;
    private static final int MAX_PASSWORD = 200;
    private static final int MAX_FAILURES = 5;
    private static final Duration LOCK = Duration.ofSeconds(60);
    private static final int MAX_SIGNUPS_PER_HOUR = 30;

    /**
     * @param stamp   changes with the password; a session holding an old stamp is signed out
     * @param managed true when the password comes from APP_PASSWORD and cannot be changed here
     */
    public record Account(String id, String email, String name, boolean owner, boolean managed, String stamp) {
    }

    /**
     * @param ownerEmail    address of the person who runs the server
     * @param ownerPassword APP_PASSWORD; blank if not set
     * @param signupCode    required to sign up when not blank
     * @param iterations    PBKDF2 work factor; lowered only by tests
     */
    public record Policy(String ownerEmail, String ownerPassword, String signupCode, boolean signupOpen,
                         int maxUsers, int iterations) {

        public static final int DEFAULT_ITERATIONS = 600_000;
    }

    private record Credential(byte[] salt, byte[] hash, int iterations) {
    }

    private record Entry(Account account, Credential credential) {
    }

    private static final class Attempts {
        private int failures;
        private Instant lockedUntil;
    }

    private static final String NAME = "accounts";
    /** How long a copy of the app trusts its list before asking whether another copy changed it. */
    private static final Duration FRESH = Duration.ofSeconds(30);

    /** One account as saved in the database. */
    private record Stored(String id, String email, String name, String stamp, byte[] salt, byte[] hash,
                          int iterations) {
    }

    private record StoredList(List<Stored> accounts) {
    }

    private final Path file;
    private final SharedData shared;
    private String version;
    private Instant checkedAt;
    private final Policy policy;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Entry> byId = new LinkedHashMap<>();
    private final Map<String, Attempts> attempts = new HashMap<>();
    private final List<Instant> signups = new ArrayList<>();
    /** Hashed against when the email is unknown, so both answers take the same time. */
    private final Credential decoy;

    /** @param file where accounts are kept; null keeps them in memory only */
    public Accounts(Path file, Policy policy, Clock clock) {
        this(file, null, policy, clock);
    }

    /** Accounts kept in the database that every copy of the app uses. */
    public static Accounts shared(SharedData data, Policy policy, Clock clock) {
        return new Accounts(null, data, policy, clock);
    }

    private Accounts(Path file, SharedData shared, Policy policy, Clock clock) {
        this.file = file;
        this.shared = shared;
        this.policy = policy;
        this.clock = clock;
        this.decoy = credential("not-a-real-password");
        load();
        String ownerEmail = normalise(policy.ownerEmail());
        if (!Text.isBlank(policy.ownerPassword()) && Text.isEmail(ownerEmail)) {
            // APP_PASSWORD is authoritative: it replaces anything saved for the owner.
            byId.values().removeIf(e -> e.account().id().equals(OWNER_ID)
                    || e.account().email().equals(ownerEmail));
            // Every copy must agree on the stamp, and it must change when the password does.
            String stamp = shared == null ? newStamp() : Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(Arrays.copyOf(shared.derive("owner\n" + policy.ownerPassword()), 12));
            byId.put(OWNER_ID, new Entry(
                    new Account(OWNER_ID, ownerEmail, "", true, true, stamp),
                    credential(policy.ownerPassword())));
        }
    }

    public boolean signupOpen() {
        return policy.signupOpen();
    }

    public boolean codeRequired() {
        return !Text.isBlank(policy.signupCode());
    }

    public String ownerEmail() {
        return normalise(policy.ownerEmail());
    }

    public synchronized boolean ownerExists() {
        sync(false);
        return byId.containsKey(OWNER_ID);
    }

    /** True until the first account exists. */
    public synchronized boolean isEmpty() {
        sync(false);
        return byId.isEmpty();
    }

    public synchronized Optional<Account> find(String id) {
        sync(false);
        if (!byId.containsKey(id)) {
            // It may have been created a moment ago by another copy of the app.
            sync(true);
        }
        return Optional.ofNullable(byId.get(id)).map(Entry::account);
    }

    /** The account behind a session, unless it was deleted or its password changed since. */
    public synchronized Optional<Account> session(String id, String stamp) {
        Optional<Account> account = find(id).filter(a -> a.stamp().equals(stamp));
        if (account.isEmpty()) {
            sync(true);
            account = find(id).filter(a -> a.stamp().equals(stamp));
        }
        return account;
    }

    /** Everyone who has an account, the owner first. */
    public synchronized List<String> ids() {
        sync(false);
        List<String> ids = new ArrayList<>(byId.keySet());
        ids.sort(Comparator.comparing((String id) -> !OWNER_ID.equals(id)));
        return ids;
    }

    /** @param local whether the request comes from the computer the server runs on */
    public Account register(String name, String email, String password, String code, boolean local) {
        String cleanName = Text.line(name);
        String cleanEmail = normalise(email);
        boolean owner = !cleanEmail.isEmpty() && cleanEmail.equals(ownerEmail());

        if (cleanName.isEmpty() || cleanName.length() > 80) {
            throw OutreachException.invalid("Enter your name, up to 80 characters.");
        }
        if (!Text.isEmail(cleanEmail)) {
            throw OutreachException.invalid("Enter a valid email address.");
        }
        checkStrength(password);
        if (owner && !local) {
            throw OutreachException.invalid("This address belongs to the owner of this server. Sign in with "
                    + "APP_PASSWORD, or create the account on the server computer.");
        }
        // The owner setting up their own machine needs no invitation.
        if (!owner) {
            if (!policy.signupOpen()) {
                throw OutreachException.invalid("New sign-ups are closed on this server.");
            }
            if (codeRequired() && !same(policy.signupCode(), code)) {
                throw OutreachException.invalid("That invite code is not right.");
            }
        }
        synchronized (this) {
            sync(true);
            refuseTaken(cleanEmail);
            countSignup(owner);
        }

        // Hashing is slow on purpose, so it happens outside the lock.
        Credential credential = credential(password);
        String id = owner ? OWNER_ID : UUID.randomUUID().toString();
        Account account = new Account(id, cleanEmail, cleanName, owner, false, newStamp());
        changing(() -> {
            refuseTaken(cleanEmail);
            byId.put(id, new Entry(account, credential));
        });
        return account;
    }

    /** Empty when the email or password is wrong. */
    public Optional<Account> login(String email, String password) {
        String key = normalise(email);
        Entry entry;
        synchronized (this) {
            refuseLocked(key);
            sync(true);
            entry = byId.values().stream().filter(e -> e.account().email().equals(key)).findFirst().orElse(null);
        }
        boolean matches = matches(entry == null ? decoy : entry.credential(), password) && entry != null;
        synchronized (this) {
            if (matches) {
                succeed(key);
                return Optional.of(entry.account());
            }
            fail(key);
            return Optional.empty();
        }
    }

    /** Returns the account with its new stamp; every other session of this user ends. */
    public Account changePassword(String id, String current, String next) {
        Entry entry = verified(id, current);
        if (entry.account().managed()) {
            throw OutreachException.conflict("This password is set by APP_PASSWORD. Change it there.");
        }
        checkStrength(next);
        Credential credential = credential(next);
        Account a = entry.account();
        Account updated = new Account(a.id(), a.email(), a.name(), a.owner(), false, newStamp());
        changing(() -> byId.put(id, new Entry(updated, credential)));
        return updated;
    }

    public void delete(String id, String password) {
        Entry entry = verified(id, password);
        if (entry.account().managed()) {
            throw OutreachException.conflict("The owner account is set by APP_PASSWORD and cannot be deleted.");
        }
        changing(() -> byId.remove(id));
    }

    private Entry verified(String id, String password) {
        Entry entry;
        synchronized (this) {
            sync(true);
            entry = byId.get(id);
            if (entry == null) {
                throw OutreachException.notFound("That account no longer exists.");
            }
            refuseLocked(entry.account().email());
        }
        boolean matches = matches(entry.credential(), password);
        synchronized (this) {
            if (!matches) {
                fail(entry.account().email());
                throw OutreachException.invalid("That password is not right.");
            }
            succeed(entry.account().email());
        }
        return entry;
    }

    // ------------------------------------------------------------------ limits

    private void refuseTaken(String email) {
        if (byId.values().stream().anyMatch(e -> e.account().email().equals(email))) {
            throw OutreachException.conflict("An account with this email already exists. Sign in instead.");
        }
    }

    private void countSignup(boolean owner) {
        if (owner) {
            return;
        }
        if (byId.size() >= policy.maxUsers()) {
            throw new OutreachException(OutreachException.Kind.LIMIT, "This server has reached its user limit.");
        }
        Instant cutoff = clock.instant().minus(Duration.ofHours(1));
        signups.removeIf(t -> t.isBefore(cutoff));
        if (signups.size() >= MAX_SIGNUPS_PER_HOUR) {
            throw new OutreachException(OutreachException.Kind.LIMIT, "Too many new accounts. Try again later.");
        }
        signups.add(clock.instant());
    }

    private void refuseLocked(String email) {
        if (shared != null) {
            if (shared.marked("locked:" + tag(email))) {
                throw new OutreachException(OutreachException.Kind.LIMIT, "Too many attempts. Wait a minute.");
            }
            return;
        }
        Attempts a = attempts.get(email);
        if (a != null && a.lockedUntil != null && clock.instant().isBefore(a.lockedUntil)) {
            throw new OutreachException(OutreachException.Kind.LIMIT, "Too many attempts. Wait a minute.");
        }
    }

    private void succeed(String email) {
        Attempts had = attempts.remove(email);
        if (shared != null && had != null) {
            shared.unmark("failures:" + tag(email));
        }
    }

    private void fail(String email) {
        if (shared != null) {
            // Counted in the database, so trying another copy of the app gains nothing.
            attempts.computeIfAbsent(email, k -> new Attempts());
            if (shared.count("failures:" + tag(email), (int) LOCK.toSeconds()) >= MAX_FAILURES) {
                shared.claim("locked:" + tag(email), (int) LOCK.toSeconds());
                shared.unmark("failures:" + tag(email));
            }
            return;
        }
        if (attempts.size() > 10_000) {
            attempts.clear();
        }
        Attempts a = attempts.computeIfAbsent(email, k -> new Attempts());
        if (++a.failures >= MAX_FAILURES) {
            a.failures = 0;
            a.lockedUntil = clock.instant().plus(LOCK);
        }
    }

    // ------------------------------------------------------------------ passwords

    private static void checkStrength(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw OutreachException.invalid("Use a password of at least " + MIN_PASSWORD + " characters.");
        }
    }

    private Credential credential(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return new Credential(salt, hash(password, salt, policy.iterations()), policy.iterations());
    }

    private static boolean matches(Credential c, String password) {
        if (password == null || password.length() > MAX_PASSWORD) {
            return false;
        }
        return MessageDigest.isEqual(c.hash(), hash(password, c.salt(), c.iterations()));
    }

    private static byte[] hash(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }

    private static boolean same(String expected, String actual) {
        return actual != null && MessageDigest.isEqual(expected.trim().getBytes(StandardCharsets.UTF_8),
                actual.trim().getBytes(StandardCharsets.UTF_8));
    }

    private String newStamp() {
        byte[] bytes = new byte[12];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().encodeToString(bytes);
    }

    private static String normalise(String email) {
        return Text.line(email).toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ the database

    /** A database key that does not spell out the address. */
    private String tag(String email) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Arrays.copyOf(shared.derive("email\n" + email), 12));
    }

    /** Picks up what other copies of the app have saved. */
    private synchronized void sync(boolean now) {
        if (shared == null
                || (!now && checkedAt != null && clock.instant().isBefore(checkedAt.plus(FRESH)))) {
            return;
        }
        String latest = shared.version(NAME);
        if (latest != null && !latest.equals(version)) {
            SharedData.Item item = shared.load(NAME);
            if (item == null) {
                return;
            }
            Account managed = byId.containsKey(OWNER_ID) && byId.get(OWNER_ID).account().managed()
                    ? byId.get(OWNER_ID).account() : null;
            byId.values().removeIf(e -> !e.account().managed());
            for (Stored s : Codec.decode(StoredList.class, item.data()).accounts()) {
                boolean owner = OWNER_ID.equals(s.id());
                if (managed != null && (owner || s.email().equals(managed.email()))) {
                    continue;
                }
                byId.put(s.id(), new Entry(new Account(s.id(), s.email(), s.name(), owner, false, s.stamp()),
                        new Credential(s.salt(), s.hash(), s.iterations())));
            }
            version = item.version();
        }
        checkedAt = clock.instant();
    }

    /** Applies a change to the list and saves it, without losing a change made elsewhere meanwhile. */
    private void changing(Runnable change) {
        if (shared == null) {
            synchronized (this) {
                change.run();
                save();
            }
            return;
        }
        shared.locked(NAME, () -> {
            synchronized (this) {
                sync(true);
                Map<String, Entry> before = new LinkedHashMap<>(byId);
                change.run();
                List<Stored> list = byId.values().stream()
                        .filter(e -> !e.account().managed())
                        .map(e -> new Stored(e.account().id(), e.account().email(), e.account().name(),
                                e.account().stamp(), e.credential().salt(), e.credential().hash(),
                                e.credential().iterations()))
                        .toList();
                try {
                    version = shared.save(NAME, Codec.encode(new StoredList(list)));
                } catch (OutreachException e) {
                    // Not saved, so it did not happen.
                    byId.clear();
                    byId.putAll(before);
                    checkedAt = null;
                    throw e;
                }
                return null;
            }
        });
    }

    // ------------------------------------------------------------------ the file

    private void load() {
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t", -1);
                if (f.length != 7) {
                    throw new IllegalStateException("Unreadable line in " + file);
                }
                Base64.Decoder b64 = Base64.getDecoder();
                boolean owner = OWNER_ID.equals(f[0]);
                String name = new String(b64.decode(f[2]), StandardCharsets.UTF_8);
                byId.put(f[0], new Entry(new Account(f[0], f[1], name, owner, false, newStamp()),
                        new Credential(b64.decode(f[4]), b64.decode(f[5]), Integer.parseInt(f[3]))));
            }
        } catch (IOException e) {
            // Starting with an empty list would let people re-register over existing accounts.
            throw new UncheckedIOException("Cannot read the accounts file " + file, e);
        }
    }

    /** Written to a temporary file first, so a crash cannot leave half a list. */
    private void save() {
        if (file == null) {
            return;
        }
        Base64.Encoder b64 = Base64.getEncoder();
        StringBuilder out = new StringBuilder("# id\temail\tname\titerations\tsalt\thash\tversion\n");
        for (Entry e : byId.values()) {
            Account a = e.account();
            if (a.managed()) {
                continue;
            }
            Credential c = e.credential();
            out.append(String.join("\t", a.id(), a.email(),
                    b64.encodeToString(a.name().getBytes(StandardCharsets.UTF_8)),
                    String.valueOf(c.iterations()), b64.encodeToString(c.salt()), b64.encodeToString(c.hash()),
                    "1")).append('\n');
        }
        try {
            Path target = file.toAbsolutePath();
            Files.createDirectories(target.getParent());
            Path temp = Files.createTempFile(target.getParent(), "users", ".tmp");
            try {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Not a POSIX file system.
            }
            Files.writeString(temp, out, StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.getLogger(Accounts.class.getName()).log(System.Logger.Level.ERROR,
                    "Could not save accounts to " + file + ". They will be lost at the next restart.", e);
        }
    }
}
