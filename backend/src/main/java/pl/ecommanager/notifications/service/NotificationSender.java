package pl.ecommanager.notifications.service;

/** Kanał powiadomień poza aplikacją. Dziś e-mail; kolejne kanały (np. Telegram) dochodzą jako nowe implementacje. */
public interface NotificationSender {
    /** Czy kanał jest skonfigurowany i włączony. */
    boolean enabled();

    /** Dlaczego kanał nie działa, albo null, gdy działa (bez danych wrażliwych). */
    String disabledReason();

    /** Adres odbiorcy w postaci zamaskowanej, do pokazania w panelu, albo null. */
    String recipientHint();

    void send(String subject, String body) throws NotificationException;
}
