package com.faisal.outreach.config;

import java.util.Properties;

import jakarta.mail.internet.MimeMessage;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

import com.faisal.outreach.core.MailGateway;
import com.faisal.outreach.core.Settings;

/**
 * JavaMail implementation. A sender is built for every call from the current
 * settings, which is why a changed password works without a restart.
 */
public class SmtpMailGateway implements MailGateway {

    private final int connectTimeout;
    private final int timeout;
    private final int writeTimeout;

    public SmtpMailGateway(int connectTimeout, int timeout, int writeTimeout) {
        this.connectTimeout = connectTimeout;
        this.timeout = timeout;
        this.writeTimeout = writeTimeout;
    }

    @Override
    public String send(Settings.Smtp smtp, Mail mail) throws Exception {
        JavaMailSenderImpl sender = sender(smtp);
        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

        helper.setFrom(mail.from(), mail.fromName());
        helper.setTo(mail.to());
        if (mail.replyTo() != null) {
            helper.setReplyTo(mail.replyTo());
        }
        if (mail.bcc() != null) {
            helper.setBcc(mail.bcc());
        }
        helper.setSubject(mail.subject());
        helper.setText(mail.body(), false);
        helper.addAttachment(mail.attachmentName(), new ByteArrayResource(mail.attachment()), "application/pdf");

        // Lets mail clients group a follow-up with the original application.
        if (mail.inReplyTo() != null) {
            message.setHeader("In-Reply-To", mail.inReplyTo());
            message.setHeader("References", mail.inReplyTo());
        }

        sender.send(message);
        return message.getMessageID();
    }

    @Override
    public void testConnection(Settings.Smtp smtp) throws Exception {
        sender(smtp).testConnection();
    }

    private JavaMailSenderImpl sender(Settings.Smtp smtp) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(smtp.host());
        sender.setPort(smtp.port());
        sender.setDefaultEncoding("UTF-8");
        if (smtp.auth()) {
            sender.setUsername(smtp.username());
            sender.setPassword(smtp.password());
        }
        Properties p = sender.getJavaMailProperties();
        p.put("mail.smtp.auth", String.valueOf(smtp.auth()));
        boolean startTls = smtp.security() == Settings.Security.STARTTLS;
        p.put("mail.smtp.starttls.enable", String.valueOf(startTls));
        p.put("mail.smtp.starttls.required", String.valueOf(startTls));
        p.put("mail.smtp.ssl.enable", String.valueOf(smtp.security() == Settings.Security.SSL));
        p.put("mail.smtp.ssl.checkserveridentity", "true");
        p.put("mail.smtp.connectiontimeout", String.valueOf(connectTimeout));
        p.put("mail.smtp.timeout", String.valueOf(timeout));
        p.put("mail.smtp.writetimeout", String.valueOf(writeTimeout));
        return sender;
    }
}
