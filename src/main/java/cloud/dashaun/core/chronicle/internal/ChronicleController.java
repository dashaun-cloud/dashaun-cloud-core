package cloud.dashaun.core.chronicle.internal;

import java.security.Principal;
import java.time.Instant;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.http.HttpStatus.CREATED;

@RestController
@RequestMapping("/api/v1")
class ChronicleController {

    private final ChronicleIngestion ingestion;
    private final ChronicleTimeline timeline;
    private final SecurityMetrics securityMetrics;

    ChronicleController(ChronicleIngestion ingestion, ChronicleTimeline timeline, SecurityMetrics securityMetrics) {
        this.ingestion = ingestion;
        this.timeline = timeline;
        this.securityMetrics = securityMetrics;
    }

    @PostMapping("/events")
    ResponseEntity<Void> ingest(@Valid @RequestBody ChronicleEvent event) {
        return ingestion.ingest(event) ? ResponseEntity.status(CREATED).build() : ResponseEntity.ok().build();
    }

    @GetMapping("/events")
    ResponseEntity<ChronicleTimeline.Page> masterTimeline(
            @RequestParam(required = false) @Nullable String domain,
            @RequestParam(required = false) @Nullable Category category,
            @RequestParam(required = false) @Nullable Instant since,
            @RequestParam(required = false) @Nullable Instant until,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @RequestParam(required = false) @Nullable String cursor,
            @Nullable Principal principal) {
        return timeline(new TimelineQuery(domain, category, since, until, limit, cursor), principal);
    }

    @GetMapping("/domains/{domain}/events")
    ResponseEntity<ChronicleTimeline.Page> domainTimeline(
            @PathVariable String domain,
            @RequestParam(required = false) @Nullable Category category,
            @RequestParam(required = false) @Nullable Instant since,
            @RequestParam(required = false) @Nullable Instant until,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @RequestParam(required = false) @Nullable String cursor,
            @Nullable Principal principal) {
        return timeline(new TimelineQuery(domain, category, since, until, limit, cursor), principal);
    }

    @GetMapping("/metrics/security")
    ResponseEntity<SecurityMetrics.Rollup> metrics(@Nullable Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(securityMetrics.rollup(principal != null));
    }

    private ResponseEntity<ChronicleTimeline.Page> timeline(TimelineQuery query, @Nullable Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(timeline.find(query, principal != null));
    }
}
