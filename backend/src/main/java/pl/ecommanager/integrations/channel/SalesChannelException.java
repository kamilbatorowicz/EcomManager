package pl.ecommanager.integrations.channel;

/** Błąd komunikacji z kanałem sprzedaży; httpStatus jest null, gdy nie doszło do odpowiedzi. */
public class SalesChannelException extends RuntimeException {
    private final Integer httpStatus;

    public SalesChannelException(String message, Integer httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
