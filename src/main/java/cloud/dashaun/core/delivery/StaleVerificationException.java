package cloud.dashaun.core.delivery;

public class StaleVerificationException extends RuntimeException {

    public StaleVerificationException(String message) {
        super(message);
    }
}
