package pl.ecommanager.notifications.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;

/**
 * Wysyłka e-mailem przez skonfigurowany serwer SMTP (spring.mail.*, zmienne MAIL_* w pliku .env). Bez adresu odbiorcy
 * albo bez serwera SMTP kanał jest wyłączony, a aplikacja działa normalnie.
 */
@Component
public class EmailNotificationSender implements NotificationSender {
    private final ObjectProvider<MailSender> mail;
    private final boolean enabled;
    private final String to;
    private final String from;
    private final boolean hostSet;

    public EmailNotificationSender(ObjectProvider<MailSender> mail,
            @Value("${notifications.enabled:false}") boolean enabled,
            @Value("${notifications.email.to:}") String to, @Value("${notifications.email.from:}") String from, @Value("${spring.mail.host:}") String host) {
        this.mail = mail;
        this.enabled = enabled;
        this.to = to == null ? "" : to.trim();
        this.from = from == null ? "" : from.trim();
        this.hostSet = host != null && !host.isBlank();
    }

    @Override
    public boolean enabled() {
        return disabledReason() == null;
    }

    @Override
    public String disabledReason() {
        if (!enabled) {
            return "Powiadomienia są wyłączone (ustaw NOTIFY_ENABLED=true).";
        }
        if (to.isEmpty()) {
            return "Brak adresu odbiorcy (NOTIFY_EMAIL_TO).";
        }
        if (!hostSet || mail.getIfAvailable() == null) {
            return "Brak konfiguracji serwera poczty (MAIL_HOST, MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD).";
        }
        return null;
    }

    @Override
    public String recipientHint() {
        return to.isEmpty() ? null : mask(to);
    }

    static String mask(String address) {
        int at = address.indexOf('@');
        if (at < 1) {
            return "***";
        }
        return address.charAt(0) + "***" + address.substring(at);
    }

    @Override
    public void send(String subject, String body) {
        String reason = disabledReason();
        if (reason != null) {
            throw new NotificationException(reason, null);
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(to);
        if (!from.isEmpty()) {
            message.setFrom(from);
        }
        message.setSubject(subject);
        message.setText(body);
        try {
            mail.getObject().send(message);
        } catch (MailException e) {
            throw new NotificationException("Nie udało się wysłać e-maila: " + e.getMessage(), e);
        }
    }
}
