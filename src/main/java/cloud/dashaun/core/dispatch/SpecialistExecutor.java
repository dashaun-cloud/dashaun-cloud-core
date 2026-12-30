package cloud.dashaun.core.dispatch;

public interface SpecialistExecutor {

    void execute(DispatchMessage message, int attempt);
}
