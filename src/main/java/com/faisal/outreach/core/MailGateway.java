package com.faisal.outreach.core;

/** The one thing the core needs from the outside world. Implemented with JavaMail in the Spring layer. */
public interface MailGateway {

    record Mail(
            String from,
            String fromName,
            String to,
            String replyTo,
            String bcc,
            String subject,
            String body,
            String attachmentName,
            byte[] attachment,
            String inReplyTo) {
    }

    /** Sends one message and returns its Message-ID (may be null). */
    String send(Settings.Smtp smtp, Mail mail) throws Exception;

    /** Signs in to the server without sending anything. */
    void testConnection(Settings.Smtp smtp) throws Exception;
}
