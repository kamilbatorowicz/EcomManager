package pl.ecommanager.integrations.source;

public class InvalidSourceUrlException extends RuntimeException {
    public InvalidSourceUrlException(String message) {
        super(message);
    }
}
