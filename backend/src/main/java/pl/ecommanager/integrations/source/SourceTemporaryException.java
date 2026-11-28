package pl.ecommanager.integrations.source;

/** Chwilowy błąd źródła (np. 429, timeout); operację można ponowić. */
public class SourceTemporaryException extends RuntimeException {
    private final Integer httpStatus;

    public SourceTemporaryException(String message, Integer httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
