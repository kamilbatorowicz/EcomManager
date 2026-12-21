package pl.ecommanager.integrations.allegro.persistence;

/** Rola połączonego konta Allegro; identyfikator rekordu w tabeli allegro_connection. */
public enum AllegroRole {
    SALES(1L),
    SUPPLIER(2L);

    private final long connectionId;

    AllegroRole(long connectionId) {
        this.connectionId = connectionId;
    }

    public long connectionId() {
        return connectionId;
    }
}
