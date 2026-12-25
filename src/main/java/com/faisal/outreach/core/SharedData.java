package com.faisal.outreach.core;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Data that every running copy of the app must see, kept in Redis. Serverless hosts start several
 * copies and stop them when idle, so nothing that matters can live in one copy's memory.
 *
 * <p>Everything stored is compressed and encrypted first (AES-256-GCM), so the database provider
 * never sees recruiter details, resumes or passwords. Each saved item carries a version, which lets
 * a copy ask "did this change?" with one small read.
 */
public final class SharedData {

    /** A stored item: its version and its content. */
    public record Item(String version, Object data) {
    }

    private static final String PREFIX = "hp:";
    private static final int LOCK_SECONDS = 60;
    private static final long LOCK_WAIT_MILLIS = 25_000;
    private static final String UNLOCK =
            "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) end return 0";

    private final KvStore store;
    private final byte[] master;
    private final SecretKeySpec cipherKey;
    private final SecureRandom random = new SecureRandom();

    /** @param secret never stored in the database; every copy of the app must be given the same one */
    public SharedData(KvStore store, String secret) {
        this.store = store;
        try {
            this.master = MessageDigest.getInstance("SHA-256")
                    .digest(("hirepost\n" + secret.trim()).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        this.cipherKey = new SecretKeySpec(derive("encryption"), "AES");
    }

    /** A value only holders of the secret can compute, for a named purpose. */
    public byte[] derive(String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(master, "HmacSHA256"));
            return mac.doFinal(purpose.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ versioned items

    /** Null if nothing has been saved under this name. */
    public String version(String name) {
        return (String) store.command("GET", PREFIX + name + ":v");
    }

    public Item load(String name) {
        String sealed = (String) store.command("GET", PREFIX + name);
        if (sealed == null) {
            return null;
        }
        Object read = Json.read(new String(open(name, sealed), StandardCharsets.UTF_8));
        return new Item((String) Json.path(read, "v"), Json.path(read, "data"));
    }

    /** Writes content and version together and returns the new version. */
    public String save(String name, Object data) {
        String version = token();
        String json = Json.write(java.util.Map.of("v", version, "data", data));
        store.command("MSET", PREFIX + name, seal(name, json.getBytes(StandardCharsets.UTF_8)),
                PREFIX + name + ":v", version);
        return version;
    }

    public void delete(String name) {
        store.command("DEL", PREFIX + name, PREFIX + name + ":v");
    }

    /** A file that never changes once written, such as a resume. */
    public void putFile(String name, byte[] content) {
        store.command("MSET", PREFIX + name, seal(name, content));
    }

    public byte[] file(String name) {
        String sealed = (String) store.command("GET", PREFIX + name);
        return sealed == null ? null : open(name, sealed);
    }

    // ------------------------------------------------------------------ locks and short-lived marks

    /** Runs the work while no other copy of the app is changing the same thing. */
    public <T> T locked(String name, Supplier<T> work) {
        String key = PREFIX + "lock:" + name;
        String owner = token();
        long deadline = System.currentTimeMillis() + LOCK_WAIT_MILLIS;
        while (!acquire(key, owner)) {
            if (System.currentTimeMillis() > deadline) {
                throw new OutreachException(OutreachException.Kind.UNAVAILABLE,
                        "Another change is still being saved. Try again in a moment.");
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        try {
            return work.get();
        } finally {
            try {
                store.command("EVAL", UNLOCK, "1", key, owner);
            } catch (OutreachException e) {
                // It expires by itself; failing here would hide what the work returned.
                System.getLogger(SharedData.class.getName()).log(System.Logger.Level.WARNING, "Lock not released");
            }
        }
    }

    private boolean acquire(String key, String owner) {
        try {
            return store.command("SET", key, owner, "NX", "EX", String.valueOf(LOCK_SECONDS)) != null;
        } catch (OutreachException unanswered) {
            // The connection may have dropped before or after the lock was taken; look.
            return owner.equals(store.command("GET", key));
        }
    }

    /** True for the first caller only, until the time runs out. */
    public boolean claim(String name, int seconds) {
        return store.command("SET", PREFIX + name, "1", "NX", "EX", String.valueOf(seconds)) != null;
    }

    public boolean marked(String name) {
        return store.command("GET", PREFIX + name) != null;
    }

    /** Counts events in a window that starts with the first one. */
    public long count(String name, int windowSeconds) {
        long total = (Long) store.command("INCR", PREFIX + name);
        if (total == 1) {
            store.command("EXPIRE", PREFIX + name, String.valueOf(windowSeconds));
        }
        return total;
    }

    public void unmark(String name) {
        store.command("DEL", PREFIX + name);
    }

    // ------------------------------------------------------------------ encryption

    private String token() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** The name is authenticated too, so one stored item cannot be swapped for another. */
    private String seal(String name, byte[] plain) {
        try {
            ByteArrayOutputStream packed = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
                gzip.write(plain);
            }
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, cipherKey, new GCMParameterSpec(128, iv));
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            byte[] secret = cipher.doFinal(packed.toByteArray());
            byte[] out = Arrays.copyOf(iv, iv.length + secret.length);
            System.arraycopy(secret, 0, out, iv.length, secret.length);
            return "v1." + Base64.getEncoder().encodeToString(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] open(String name, String sealed) {
        try {
            byte[] in = Base64.getDecoder().decode(sealed.substring(sealed.indexOf('.') + 1));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, cipherKey, new GCMParameterSpec(128, in, 0, 12));
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            byte[] packed = cipher.doFinal(in, 12, in.length - 12);
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(packed))) {
                return gzip.readAllBytes();
            }
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            // Carrying on as if nothing were stored would overwrite it at the next save.
            System.getLogger(SharedData.class.getName()).log(System.Logger.Level.ERROR,
                    "Cannot read '" + name + "' from the database. It was written with a different DATA_KEY "
                            + "or database token.");
            throw new OutreachException(OutreachException.Kind.UNAVAILABLE,
                    "Saved data cannot be read. The database key has changed.");
        }
    }
}
