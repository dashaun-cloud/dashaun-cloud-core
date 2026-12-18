package cloud.dashaun.core.github.internal;

import cloud.dashaun.core.chronicle.EventIngestion;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT;

/**
 * Receives GitHub webhook deliveries. Responses show up in the webhook's delivery log on GitHub: 201 stored,
 * 200 duplicate, 204 nothing to record, 401 bad signature.
 */
@RestController
@EnableConfigurationProperties(GitHubWebhookProperties.class)
class GitHubWebhookController {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookController.class);

    private final GitHubSignature signature;
    private final GitHubEventMapper mapper;
    private final EventIngestion ingestion;
    private final JsonMapper json;
    private final Validator validator;

    GitHubWebhookController(GitHubWebhookProperties properties, GitHubEventMapper mapper, EventIngestion ingestion,
            JsonMapper json, Validator validator) {
        this.signature = new GitHubSignature(properties.webhookSecret());
        this.mapper = mapper;
        this.ingestion = ingestion;
        this.json = json;
        this.validator = validator;
    }

    @PostMapping("/api/v1/webhooks/github")
    ResponseEntity<Void> receive(@RequestHeader(name = "X-GitHub-Event", required = false) @Nullable String eventType,
            @RequestHeader(name = "X-GitHub-Delivery", required = false) @Nullable String delivery,
            @RequestHeader(name = "X-Hub-Signature-256", required = false) @Nullable String signatureHeader,
            @RequestBody(required = false) byte @Nullable [] body) {
        byte[] payload = body == null ? new byte[0] : body;
        if (!signature.matches(payload, signatureHeader)) {
            return ResponseEntity.status(UNAUTHORIZED).build();
        }
        if (eventType == null) {
            return ResponseEntity.status(BAD_REQUEST).build();
        }
        try {
            var event = mapper.map(eventType, json.readTree(payload)).orElse(null);
            if (event == null) {
                log.debug("Ignoring GitHub {} delivery {}", eventType, delivery);
                return ResponseEntity.noContent().build();
            }
            var violations = validator.validate(event);
            if (!violations.isEmpty()) {
                log.warn("GitHub {} delivery {} mapped to an invalid Chronicle event: {}", eventType, delivery,
                        violations);
                return ResponseEntity.status(UNPROCESSABLE_CONTENT).build();
            }
            boolean created = ingestion.ingest(event);
            log.info("GitHub {} delivery {} -> Chronicle event {} ({})", eventType, delivery, event.id(),
                    created ? "created" : "duplicate");
            return created ? ResponseEntity.status(CREATED).build() : ResponseEntity.ok().build();
        } catch (JacksonException | IllegalArgumentException ex) {
            log.warn("Rejected malformed GitHub {} delivery {}: {}", eventType, delivery, ex.getMessage());
            return ResponseEntity.status(BAD_REQUEST).build();
        }
    }
}
