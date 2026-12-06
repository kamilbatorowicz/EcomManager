package pl.ecommanager.fx.client;

/** Błąd pobierania kursu walut; httpStatus jest null, gdy nie doszło do odpowiedzi. */
public class FxException extends RuntimeException {
    private final Integer httpStatus;

    public FxException(String message, Integer httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
