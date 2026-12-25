package com.faisal.outreach.config;

import com.faisal.outreach.core.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.ZoneId;

/** Turns environment variables into accounts and the owner's starting settings. */
@Configuration
public class AppConfig {

    private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

    @Bean
    public Clock clock(Environment env) {
        String zone = env.getProperty("outreach.timezone", "Asia/Kolkata");
        try {
            return Clock.system(ZoneId.of(zone));
        } catch (DateTimeException e) {
            log.warn("Unknown time zone '{}', using UTC", zone);
            return Clock.systemUTC();
        }
    }

    @Bean
    public MailGateway mailGateway(Environment env) {
        return new SmtpMailGateway(
                env.getProperty("spring.mail.properties.mail.smtp.connectiontimeout", Integer.class, 10000),
                env.getProperty("spring.mail.properties.mail.smtp.timeout", Integer.class, 10000),
                env.getProperty("spring.mail.properties.mail.smtp.writetimeout", Integer.class, 10000));
    }

    @Bean
    public Hosting hosting() {
        Hosting hosting = Hosting.from(System.getenv());
        if (hosting.shared()) {
            log.info("Saving data in the shared database.");
        } else if (hosting.serverless()) {
            log.warn("NO DATABASE CONNECTED. This host runs several copies of the app and stops them when "
                    + "idle, so accounts, sign-ins and data will be lost. Connect Upstash Redis to the project.");
        }
        return hosting;
    }

    @Bean
    public Sessions sessions(Hosting hosting, Clock clock) {
        return new Sessions(hosting.shared() ? hosting.data().derive("sessions") : null, clock);
    }

    @Bean
    public Accounts accounts(Environment env, Clock clock, Hosting hosting) {
        String file = env.getProperty("outreach.users-file", "outreach-users.tsv").trim();
        Accounts.Policy policy = new Accounts.Policy(
                env.getProperty("outreach.owner-email", ""),
                env.getProperty("outreach.access-password", ""),
                env.getProperty("outreach.signup-code", ""),
                env.getProperty("outreach.allow-signup", Boolean.class, true),
                env.getProperty("outreach.max-users", Integer.class, 50),
                Accounts.Policy.DEFAULT_ITERATIONS);
        if (hosting.shared()) {
            return Accounts.shared(hosting.data(), policy, clock);
        }
        if (file.isEmpty()) {
            log.warn("OUTREACH_USERS_FILE is empty: accounts are lost at every restart.");
        }
        return new Accounts(file.isEmpty() ? null : Path.of(file), policy, clock);
    }

    @Bean(destroyMethod = "close")
    public Workspaces workspaces(Environment env, Accounts accounts, MailGateway mail, Clock clock,
                                 Hosting hosting) {
        String resumePath = env.getProperty("outreach.resume-path", "").trim();
        byte[] resume = null;
        String resumeName = "resume.pdf";
        if (!resumePath.isEmpty()) {
            Resource resource = resumePath.startsWith("classpath:")
                    ? new ClassPathResource(resumePath.substring("classpath:".length()))
                    : new FileSystemResource(resumePath);
            try (InputStream in = resource.getInputStream()) {
                resume = in.readAllBytes();
                resumeName = resource.getFilename();
            } catch (IOException e) {
                log.warn("Resume not found at {}. Upload one from the Resumes page.", resumePath);
            }
        }
        OutreachLogService outreachLog =
                new OutreachLogService(env.getProperty("outreach.log-path", "outreach-log.csv"), clock);
        String aiProvider = env.getProperty("outreach.ai-provider", "").trim();
        Requests.AiChange ai = aiProvider.isEmpty() ? null : new Requests.AiChange(aiProvider,
                env.getProperty("outreach.ai-api-key", "").trim(), env.getProperty("outreach.ai-model", "").trim(), null);
        Workspaces.Owner owner = new Workspaces.Owner(initialSettings(env), resumeName, resume, outreachLog, ai);
        return new Workspaces(accounts, owner, mail, InetAddress::getAllByName, clock, AiTransport.http(),
                hosting.data()).start();
    }

    @Bean
    public AccessPolicy accessPolicy(Environment env, Clock clock) {
        return new AccessPolicy(env.getProperty("outreach.access-password", ""), clock);
    }

    private static Settings initialSettings(Environment env) {
        int port = env.getProperty("spring.mail.port", Integer.class, 587);
        boolean startTls = env.getProperty(
                "spring.mail.properties.mail.smtp.starttls.enable", Boolean.class, true);
        Settings.Security security = port == 465 ? Settings.Security.SSL
                : startTls ? Settings.Security.STARTTLS : Settings.Security.NONE;
        String password = env.getProperty("spring.mail.password", "");
        String host = env.getProperty("spring.mail.host", "smtp.gmail.com");
        if (host.endsWith("gmail.com")) {
            password = password.replaceAll("\\s", "");
        }
        return new Settings(
                env.getProperty("outreach.dry-run", Boolean.class, true),
                new Settings.Smtp(host, port, security,
                        env.getProperty("spring.mail.properties.mail.smtp.auth", Boolean.class, true),
                        env.getProperty("spring.mail.username", ""), password),
                new Settings.Profile(
                        env.getProperty("outreach.sender-name", "Faisal Ali"),
                        env.getProperty("outreach.sender-title", "Java Backend Engineer"),
                        env.getProperty("outreach.sender-phone", ""),
                        env.getProperty("outreach.sender-linkedin", ""),
                        "", "", "", false),
                Settings.Rules.defaults(),
                null, null, null);
    }
}
