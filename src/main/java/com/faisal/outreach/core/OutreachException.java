package com.faisal.outreach.core;

/** A problem the user can act on. The message is shown in the UI as written. */
public class OutreachException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Kind { INVALID, NOT_FOUND, CONFLICT, DUPLICATE, LIMIT, UNAVAILABLE }

    private final Kind kind;

    public OutreachException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    static OutreachException invalid(String message) {
        return new OutreachException(Kind.INVALID, message);
    }

    static OutreachException notFound(String message) {
        return new OutreachException(Kind.NOT_FOUND, message);
    }

    static OutreachException conflict(String message) {
        return new OutreachException(Kind.CONFLICT, message);
    }
}
