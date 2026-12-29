package cloud.dashaun.core.reconcile;

public enum ProjectStatus {
    BACKLOG(0, "Backlog", false),
    READY(10, "Ready", false),
    RUNNING(20, "Running", false),
    REVIEWING(30, "Reviewing", false),
    DEPLOYING(40, "Deploying", false),
    BLOCKED(45, "Blocked", false),
    VERIFIED(50, "Verified", true);

    private final int rank;
    private final String displayName;
    private final boolean terminal;

    ProjectStatus(int rank, String displayName, boolean terminal) {
        this.rank = rank;
        this.displayName = displayName;
        this.terminal = terminal;
    }

    public int rank() {
        return rank;
    }

    public String displayName() {
        return displayName;
    }

    public boolean isTerminal() {
        return terminal;
    }
}
