package cloud.dashaun.core.publisher;

public class PatchVerificationException extends RuntimeException {

    private final Reason reason;

    public PatchVerificationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    public enum Reason {
        EMPTY_PATCH,
        UNAUTHORIZED_PATH,
        PATH_TRAVERSAL,
        UNSUPPORTED_FILE_MODE,
        STALE_BASE,
        STALE_HEAD,
        PROTECTED_BRANCH,
        UNEXPECTED_FILES,
        SECRET_LEAKAGE
    }
}
