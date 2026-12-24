package com.faisal.outreach.core;

/** Turns mail exceptions into something a person can act on. */
final class MailErrors {

    private MailErrors() {
    }

    static String describe(Throwable error, Settings.Smtp smtp) {
        if (error instanceof OutreachException) {
            return error.getMessage();
        }
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String type = root.getClass().getSimpleName();
        String message = Text.line(root.getMessage());
        String all = type + " " + message;

        if (all.contains("AuthenticationFailed") || all.contains("535")) {
            return smtp.host().contains("gmail")
                    ? "Gmail refused the sign-in. Check the address and use a Google App Password, not your normal password."
                    : "The mail server refused the username or password.";
        }
        if (all.contains("UnknownHost")) {
            return "Can't find the mail server " + smtp.host() + ". Check the host name.";
        }
        if (all.contains("ConnectException") || all.contains("SocketTimeout")
                || all.contains("MailConnectException") || all.contains("Couldn't connect")) {
            return "Couldn't reach " + smtp.host() + ":" + smtp.port()
                    + ". Check the port and whether your network or host blocks outgoing mail.";
        }
        String text = message.isEmpty() ? type : type + ": " + message;
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }
}
