package cloud.dashaun.core.intake;

public class UnauthorizedCallerException extends RuntimeException {

    public UnauthorizedCallerException(String message) {
        super(message);
    }
}
