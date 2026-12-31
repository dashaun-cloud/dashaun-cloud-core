package cloud.dashaun.core.scheduler;

public enum WorkPriority {
    INCIDENT(100),
    SECURITY_PATCH(80),
    EXPLICIT_REQUEST(60),
    SMALL_IMPROVEMENT(40);

    private final int rank;

    WorkPriority(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }
}
