package com.flowforge.identity;

import java.net.URI;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import jakarta.annotation.PreDestroy;

@Component
class AccountMail {
    record Delivery(String email, String purpose, String token) {
        public String toString() { return "Delivery[redacted]"; }
    }

    private final JavaMailSenderImpl sender = new JavaMailSenderImpl();
    private final ThreadPoolExecutor queue = new ThreadPoolExecutor(1, 3, 60, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100), Thread.ofVirtual().factory());
    private final String origin;
    private final String from;
    private final boolean capture;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AccountMail.class);

    AccountMail(Environment env, @Value("${FLOWFORGE_PUBLIC_URL:}") String origin,
            @Value("${FLOWFORGE_SMTP_HOST:}") String host, @Value("${FLOWFORGE_SMTP_PORT:587}") int port,
            @Value("${FLOWFORGE_SMTP_USER:}") String username, @Value("${FLOWFORGE_SMTP_PASSWORD:}") String password,
            @Value("${FLOWFORGE_MAIL_FROM:}") String from) {
        this.origin = origin;
        this.from = from;
        capture = env.matchesProfiles("demo") && host.equals("mailpit");
        if (host.isBlank()) return;
        URI url = URI.create(origin);
        if (url.getHost()==null || !url.getPath().isEmpty() || url.getUserInfo()!=null || url.getQuery()!=null
                || url.getFragment()!=null || from.isBlank() || (capture
                ? !url.getHost().equals("127.0.0.1") || !"http".equals(url.getScheme())
                : !"https".equals(url.getScheme()) || host.equals("mailpit"))) {
            throw new IllegalStateException("Check public origin, mail sender and SMTP profile");
        }
        sender.setHost(host);
        sender.setPort(port);
        if (!username.isBlank()) {
            sender.setUsername(username);
            sender.setPassword(password);
        }
        var p = sender.getJavaMailProperties();
        p.setProperty("mail.smtp.auth", Boolean.toString(!username.isBlank()));
        p.setProperty("mail.smtp.starttls.enable", Boolean.toString(!capture));
        p.setProperty("mail.smtp.starttls.required", Boolean.toString(!capture));
        p.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        for (String key : new String[]{"connectiontimeout","timeout","writetimeout"}) p.setProperty("mail.smtp."+key,"8000");
    }

    boolean configured() { return sender.getHost()!=null; }
    boolean capture() { return capture; }

    @TransactionalEventListener
    public void deliver(Delivery d) {
        if (!configured() || (!capture && d.email().matches(".*(\\.invalid|\\.test|\\.example|[@.]example\\.(com|org|net))$"))) return;
        try {
            queue.execute(() -> {
                try {
                    boolean reset = d.purpose().equals("RESET");
                    var mail = new SimpleMailMessage();
                    mail.setFrom(from);
                    mail.setTo(d.email());
                    mail.setSubject(reset ? "Reset your FlowForge password" : "Verify your FlowForge email");
                    mail.setText("Open this single-use link to continue:\n" + origin +
                            (reset ? "/reset-password#" : "/verify-email#") + d.token()
                            + "\n\nIf you did not request this, ignore this email.");
                    sender.send(mail);
                } catch (RuntimeException failure) {
                    log.error("Account email delivery failed. Check SMTP settings and request a new link.");
                }
            });
        } catch (RejectedExecutionException full) {
            log.error("Account email queue full. Request a new link.");
        }
    }

    @PreDestroy void stop() { queue.shutdown(); }
}
