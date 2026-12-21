package pl.ecommanager.notifications;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import pl.ecommanager.notifications.service.EmailNotificationSender;
import pl.ecommanager.notifications.service.NotificationException;

class EmailNotificationSenderTest {
    @SuppressWarnings("unchecked")
    private ObjectProvider<MailSender> provider(MailSender mail) {
        ObjectProvider<MailSender> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(mail);
        org.mockito.Mockito.when(provider.getObject()).thenReturn(mail);
        return provider;
    }

    @Test
    void disabledFlagTurnsChannelOff() {
        var sender = new EmailNotificationSender(provider(mock(MailSender.class)), false, "me@example.com", "", "smtp");
        assertFalse(sender.enabled());
        assertTrue(sender.disabledReason().contains("NOTIFY_ENABLED"));
    }

    @Test
    void missingRecipientTurnsChannelOff() {
        var sender = new EmailNotificationSender(provider(mock(MailSender.class)), true, " ", "", "smtp");
        assertFalse(sender.enabled());
        assertTrue(sender.disabledReason().contains("NOTIFY_EMAIL_TO"));
    }

    @Test
    void missingMailServerTurnsChannelOff() {
        assertFalse(new EmailNotificationSender(provider(null), true, "me@example.com", "", "smtp").enabled());
        assertFalse(new EmailNotificationSender(provider(mock(MailSender.class)), true, "me@example.com", "", "")
                .enabled());
    }

    @Test
    void recipientIsMaskedInHint() {
        var sender = new EmailNotificationSender(provider(mock(MailSender.class)), true, "kamil@example.com", "",
                "smtp");
        assertEquals("k***@example.com", sender.recipientHint());
        assertNull(new EmailNotificationSender(provider(null), true, "", "", "").recipientHint());
    }

    @Test
    void sendsMessageToConfiguredRecipient() {
        MailSender mail = mock(MailSender.class);
        var sender = new EmailNotificationSender(provider(mail), true, "me@example.com", "app@example.com", "smtp");

        sender.send("Temat", "Treść");

        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(message.capture());
        assertEquals("me@example.com", message.getValue().getTo()[0]);
        assertEquals("app@example.com", message.getValue().getFrom());
        assertEquals("Temat", message.getValue().getSubject());
        assertEquals("Treść", message.getValue().getText());
    }

    @Test
    void mailFailureBecomesNotificationException() {
        MailSender mail = mock(MailSender.class);
        doThrow(new MailSendException("connection refused")).when(mail).send(any(SimpleMailMessage.class));
        var sender = new EmailNotificationSender(provider(mail), true, "me@example.com", "", "smtp");

        NotificationException e = assertThrows(NotificationException.class, () -> sender.send("a", "b"));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().contains("connection refused"));
    }

    @Test
    void sendWhileDisabledFailsWithReason() {
        var sender = new EmailNotificationSender(provider(null), true, "me@example.com", "", "");
        assertThrows(NotificationException.class, () -> sender.send("a", "b"));
    }
}
