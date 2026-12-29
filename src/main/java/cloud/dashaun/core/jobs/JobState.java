package cloud.dashaun.core.jobs;

import java.util.EnumSet;
import java.util.Set;

public enum JobState {
    RECEIVED,
    PLANNED,
    QUEUED,
    RUNNING,
    VALIDATING,
    REVIEWING,
    MERGING,
    DEPLOYING,
    VERIFIED,
    RETRY_PENDING,
    BLOCKED,
    CANCELLED,
    QUARANTINED,
    ROLLED_BACK;

    private static final Set<JobState> TERMINAL = EnumSet.of(VERIFIED, CANCELLED, QUARANTINED, ROLLED_BACK);
    private static final Set<JobState> IN_FLIGHT = EnumSet.of(RUNNING, VALIDATING, REVIEWING, MERGING, DEPLOYING);

    public boolean isTerminal() {
        return TERMINAL.contains(this);
    }

    public boolean isActive() {
        return !isTerminal();
    }

    public boolean isInFlight() {
        return IN_FLIGHT.contains(this);
    }

    public boolean canTransitionTo(JobState target) {
        return switch (this) {
            case RECEIVED -> target == PLANNED || target == QUEUED || target == BLOCKED || target == CANCELLED;
            case PLANNED -> target == QUEUED || target == BLOCKED || target == CANCELLED;
            case QUEUED -> target == RUNNING || target == RETRY_PENDING || target == BLOCKED || target == CANCELLED;
            case RUNNING -> target == VALIDATING || target == RETRY_PENDING || target == BLOCKED
                    || target == CANCELLED || target == QUARANTINED;
            case VALIDATING -> target == REVIEWING || target == RETRY_PENDING || target == BLOCKED
                    || target == CANCELLED || target == QUARANTINED;
            case REVIEWING -> target == MERGING || target == RETRY_PENDING || target == BLOCKED
                    || target == CANCELLED || target == QUARANTINED;
            case MERGING -> target == DEPLOYING || target == RETRY_PENDING || target == BLOCKED
                    || target == CANCELLED || target == QUARANTINED;
            case DEPLOYING -> target == VERIFIED || target == ROLLED_BACK || target == RETRY_PENDING
                    || target == BLOCKED || target == CANCELLED || target == QUARANTINED;
            case RETRY_PENDING -> target == QUEUED || target == BLOCKED || target == CANCELLED || target == QUARANTINED;
            case BLOCKED -> target == QUEUED || target == RETRY_PENDING || target == CANCELLED || target == QUARANTINED;
            case VERIFIED, CANCELLED, QUARANTINED, ROLLED_BACK -> false;
        };
    }
}
