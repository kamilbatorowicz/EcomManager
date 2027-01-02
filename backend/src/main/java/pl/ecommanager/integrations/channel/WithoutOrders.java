package pl.ecommanager.integrations.channel;

/**
 * Kanał, który jeszcze nie czyta zamówień. Import zamówień i sprzedaży go pomija, bo pusta lista oznaczałaby
 * „nic nie sprzedano” i zapisałaby w prognozach zerową sprzedaż.
 */
public interface WithoutOrders {
}
