package cloud.dashaun.core.intake.internal;

import java.math.BigDecimal;
import java.util.List;
import cloud.dashaun.core.publisher.PauseControl;
import cloud.dashaun.core.scheduler.ContinuousScheduler;
import cloud.dashaun.core.scheduler.WorkPriority;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty(name = "factory.core-docs.enabled", havingValue = "true")
record CoreDocsQueue(CallerAuthenticator auth, ContinuousScheduler scheduler, PauseControl pause,
        @Value("${factory.core-docs.approved-base}") String approvedBase) {
    static final String DOMAIN = "core.dashaun.cloud";
    static final String REPO = "dashaun-cloud/dashaun-cloud-core";
    static final List<String> PATHS = List.of("docs/software-factory/experiments/013-continuous-bounded-scheduler.md");

    record Request(String baseSha) {}

    boolean stopped() {
        return pause.isPaused(DOMAIN) || scheduler.isRepositoryQuarantined(REPO);
    }

    // The operator pins one verified main revision. All retries share the same durable queue key.
    @PostMapping("/api/v1/factory/core-docs")
    ContinuousScheduler.EnqueueWorkResult submit(HttpServletRequest http, @RequestBody Request request) {
        if (!auth.authenticate(http).canWrite(DOMAIN)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (stopped()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if (request.baseSha() == null || !request.baseSha().matches("[a-f0-9]{40}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!approvedBase.equals(request.baseSha())) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return scheduler.enqueue(new ContinuousScheduler.WorkRequest("core-docs-" + approvedBase,
                DOMAIN, WorkPriority.SMALL_IMPROVEMENT, approvedBase,
                "Explain how to distinguish the scheduler fixture from a live delivery.", null,
                PATHS, 0, BigDecimal.ZERO, 1));
    }
}
