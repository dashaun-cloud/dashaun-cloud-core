package cloud.dashaun.core.jobs;

public class InvalidJobTransitionException extends RuntimeException {

    public InvalidJobTransitionException(String message) {
        super(message);
    }
}
