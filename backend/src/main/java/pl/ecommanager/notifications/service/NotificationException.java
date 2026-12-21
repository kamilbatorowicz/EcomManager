package pl.ecommanager.notifications.service;

/** Nie udało się wysłać powiadomienia (np. serwer poczty odrzucił wiadomość). */
public class NotificationException extends RuntimeException {
    public NotificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
