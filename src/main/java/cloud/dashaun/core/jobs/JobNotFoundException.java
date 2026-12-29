package cloud.dashaun.core.jobs;

public class JobNotFoundException extends RuntimeException {

    public JobNotFoundException(String jobId) {
        super("Factory job not found: " + jobId);
    }
}
