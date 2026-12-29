package cloud.dashaun.core.publisher;

public class GitHubAccessDeniedException extends RuntimeException {

    private final int statusCode;

    public GitHubAccessDeniedException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }
}
