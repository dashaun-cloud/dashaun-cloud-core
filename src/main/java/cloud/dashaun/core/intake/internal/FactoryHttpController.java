package cloud.dashaun.core.intake.internal;

import java.util.List;

import cloud.dashaun.core.intake.FactoryCaller;
import cloud.dashaun.core.intake.FactoryIntake;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/factory")
class FactoryHttpController {

    private final CallerAuthenticator authenticator;
    private final FactoryIntake intake;

    FactoryHttpController(CallerAuthenticator authenticator, FactoryIntake intake) {
        this.authenticator = authenticator;
        this.intake = intake;
    }

    @GetMapping("/projects")
    ResponseEntity<ProjectsResponse> projects(HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ProjectsResponse(intake.projects(caller)));
    }

    @PostMapping("/jobs")
    ResponseEntity<FactoryIntake.SubmitResponse> submit(
            @RequestBody SubmitPayload payload,
            HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        FactoryIntake.SubmitRequest request = new FactoryIntake.SubmitRequest(
                payload.requestId(),
                payload.domain(),
                payload.baseSha(),
                payload.instruction(),
                payload.allowedPaths(),
                payload.runtimeSpace(),
                payload.maxAttempts(),
                payload.timeoutSeconds());
        FactoryIntake.SubmitResponse response = intake.submit(caller, request);
        HttpStatus status = response.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    @GetMapping("/jobs")
    ResponseEntity<HistoryResponse> history(
            @RequestParam(required = false) @Nullable String domain,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new HistoryResponse(intake.history(caller, domain, limit)));
    }

    @GetMapping("/jobs/{jobId}")
    ResponseEntity<FactoryIntake.JobStatus> status(@PathVariable String jobId, HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intake.status(caller, jobId));
    }

    @GetMapping("/jobs/{jobId}/diff")
    ResponseEntity<FactoryIntake.JobDiff> diff(@PathVariable String jobId, HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intake.diff(caller, jobId));
    }

    @GetMapping("/jobs/{jobId}/evidence")
    ResponseEntity<FactoryIntake.JobEvidence> evidence(@PathVariable String jobId, HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intake.evidence(caller, jobId));
    }

    @PostMapping("/jobs/{jobId}/cancel")
    ResponseEntity<FactoryIntake.CancelResult> cancel(
            @PathVariable String jobId,
            @RequestBody CancelPayload payload,
            HttpServletRequest http) {
        FactoryCaller caller = authenticator.authenticate(http);
        String reason = payload == null || payload.reason() == null ? "" : payload.reason();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intake.cancel(caller, jobId, reason));
    }

    record ProjectsResponse(List<FactoryIntake.ProjectSummary> projects) {
    }

    record HistoryResponse(List<FactoryIntake.HistoryItem> jobs) {
    }

    record SubmitPayload(
            String requestId,
            String domain,
            String baseSha,
            String instruction,
            @Nullable List<String> allowedPaths,
            @Nullable String runtimeSpace,
            @Nullable Integer maxAttempts,
            @Nullable Integer timeoutSeconds) {
    }

    record CancelPayload(@Nullable String reason) {
    }
}
