package com.faisal.outreach.core;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Set;

/**
 * Limits where other users may make this server connect. Without it, anyone with an account
 * could type an internal host name as their "mail server" and probe the server's own network.
 * The owner is not limited.
 */
public final class SmtpGuard implements MailGateway {

    /** Resolves a host name. Replaced in tests. */
    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static final Set<Integer> PORTS = Set.of(25, 465, 587, 2525);

    private final MailGateway delegate;
    private final Resolver resolver;

    public SmtpGuard(MailGateway delegate, Resolver resolver) {
        this.delegate = delegate;
        this.resolver = resolver;
    }

    @Override
    public String send(Settings.Smtp smtp, Mail mail) throws Exception {
        check(smtp);
        return delegate.send(smtp, mail);
    }

    @Override
    public void testConnection(Settings.Smtp smtp) throws Exception {
        check(smtp);
        delegate.testConnection(smtp);
    }

    /** Throws if these settings are not an ordinary, public, encrypted mail server. */
    void check(Settings.Smtp smtp) {
        if (!PORTS.contains(smtp.port())) {
            throw OutreachException.invalid("Use port 587 or 465 (25 and 2525 also work).");
        }
        if (smtp.security() == Settings.Security.NONE || !smtp.auth()) {
            throw OutreachException.invalid("The mail server must use a password and encryption.");
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(smtp.host());
        } catch (UnknownHostException e) {
            throw OutreachException.invalid("Can't find the mail server " + smtp.host() + ". Check the host name.");
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw OutreachException.invalid(
                        "Use your email provider's server, for example smtp.gmail.com.");
            }
        }
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        if (a instanceof Inet4Address) {
            boolean carrierNat = first == 100 && second >= 64 && second <= 127;
            boolean benchmarking = first == 198 && (second == 18 || second == 19);
            return first != 0 && first < 240 && !carrierNat && !benchmarking;
        }
        // IPv6 unique local addresses, fc00::/7.
        return !(a instanceof Inet6Address) || (first & 0xfe) != 0xfc;
    }
}
