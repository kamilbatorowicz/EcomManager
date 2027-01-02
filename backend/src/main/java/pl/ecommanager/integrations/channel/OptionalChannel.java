package pl.ecommanager.integrations.channel;

/**
 * Kanał, którego użytkownik może nie mieć. Nieskonfigurowany jest pomijany przy imporcie zamówień i sprzedaży, bo
 * pusta lista oznaczałaby „nic nie sprzedano”.
 */
public interface OptionalChannel {
    boolean configured();
}
