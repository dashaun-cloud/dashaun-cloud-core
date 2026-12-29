package cloud.dashaun.core.publisher;

import java.util.Optional;

public interface PauseControl {

    String GLOBAL_SCOPE = "GLOBAL";

    void pauseGlobal(String reason);

    void resumeGlobal();

    void pauseDomain(String domain, String reason);

    void resumeDomain(String domain);

    boolean isPaused(String domain);

    Optional<String> pauseReason(String domain);
}
