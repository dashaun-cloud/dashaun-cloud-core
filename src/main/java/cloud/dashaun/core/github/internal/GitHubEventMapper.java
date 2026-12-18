package cloud.dashaun.core.github.internal;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import cloud.dashaun.core.chronicle.ChronicleEvent;
import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import cloud.dashaun.core.chronicle.EventDetails;
import cloud.dashaun.core.chronicle.EventDetails.SecurityStatus;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Maps GitHub webhook payloads to Chronicle events. Deliveries that carry nothing for the Chronicle map to
 * {@link Optional#empty()}.
 *
 * <p>Event ids are name-based UUIDs derived from what happened (for example the release id), so a redelivery,
 * or the same event arriving through both a repository and an organization webhook, is stored only once.
 */
@Component
class GitHubEventMapper {

    static final String SOURCE = "github-webhook";
    static final String DEPENDABOT = "dependabot[bot]";
    private static final int MAX_SUMMARY = 1024;
    private static final Pattern BUMP = Pattern.compile("(?i)^bump (\\S+) from (\\S+) to (\\S+)");

    private final GitHubWebhookProperties properties;

    GitHubEventMapper(GitHubWebhookProperties properties) {
        this.properties = properties;
    }

    Optional<ChronicleEvent> map(String eventType, JsonNode payload) {
        return switch (eventType) {
            case "release" -> release(payload);
            case "dependabot_alert" -> dependabotAlert(payload);
            case "pull_request" -> dependabotUpgrade(payload);
            default -> Optional.empty();
        };
    }

    /** {@code release.published} becomes a RELEASE event. Drafts never fire {@code published}. */
    private Optional<ChronicleEvent> release(JsonNode payload) {
        JsonNode release = payload.path("release");
        String tag = text(release, "tag_name");
        if (!"published".equals(text(payload, "action")) || tag == null) {
            return Optional.empty();
        }
        String version = tag.matches("[vV]\\d.*") ? tag.substring(1) : tag;
        String sbomUrl = null;
        for (JsonNode asset : release.path("assets")) {
            String name = text(asset, "name");
            if (name != null && name.endsWith(".cdx.json")) {
                sbomUrl = text(asset, "browser_download_url");
                break;
            }
        }
        var details = new EventDetails.ReleaseDetails(version, tag, release.path("prerelease").asBoolean(false),
                text(release, "html_url"), sbomUrl);
        Repository repository = Repository.of(payload);
        return Optional.of(event(key("release", release.path("id").asString(), "published"),
                instant(release, "published_at"), repository, Category.RELEASE,
                "Released " + repository.fullName() + " " + version,
                repository.isPrivate() ? Visibility.GITHUB_AUTH : Visibility.PUBLIC, details));
    }

    /**
     * Dependabot alerts become SECURITY events. Open findings stay {@code GITHUB_AUTH} so the public timeline
     * never shows a vulnerability that is still unpatched; fixes and dismissals as "not used" or "inaccurate"
     * are public for public repositories.
     */
    private Optional<ChronicleEvent> dependabotAlert(JsonNode payload) {
        String action = text(payload, "action");
        JsonNode alert = payload.path("alert");
        SecurityStatus status = switch (action == null ? "" : action) {
            case "created", "reopened", "auto_reopened", "reintroduced" -> SecurityStatus.DETECTED;
            case "fixed" -> SecurityStatus.PATCHED;
            case "dismissed" -> switch (String.valueOf(text(alert, "dismissed_reason"))) {
                case "not_used", "inaccurate" -> SecurityStatus.AVOIDED;
                default -> null;
            };
            default -> null;
        };
        JsonNode advisory = alert.path("security_advisory");
        String advisoryId = Optional.ofNullable(text(advisory, "cve_id")).orElse(text(advisory, "ghsa_id"));
        String packageName = text(alert.path("dependency").path("package"), "name");
        if (status == null || advisoryId == null || packageName == null) {
            return Optional.empty();
        }
        String severity = Optional.ofNullable(text(advisory, "severity"))
                .or(() -> Optional.ofNullable(text(alert.path("security_vulnerability"), "severity")))
                .map(value -> value.toUpperCase(Locale.ROOT)).orElse(null);
        Instant when = instant(alert, "updated_at");
        var details = new EventDetails.SecurityDetails(advisoryId, severity, status,
                instantOrNull(advisory, "published_at"),
                status == SecurityStatus.PATCHED ? instantOrNull(alert, "fixed_at") : null,
                packageName, null, null);
        Repository repository = Repository.of(payload);
        Visibility visibility = repository.isPrivate() || status == SecurityStatus.DETECTED
                ? Visibility.GITHUB_AUTH : Visibility.PUBLIC;
        String summary = switch (status) {
            case DETECTED -> "Dependabot detected " + advisoryId + " in " + packageName;
            case PATCHED -> "Fixed " + advisoryId + " in " + packageName;
            default -> "Dismissed " + advisoryId + " in " + packageName + " as not affecting the app";
        };
        return Optional.of(event(key("dependabot_alert", repository.id(), alert.path("number").asString(),
                action, when.toString()), when, repository, Category.SECURITY, summary, visibility, details));
    }

    /** A merged Dependabot pull request titled "Bump X from A to B" becomes an UPGRADE event. */
    private Optional<ChronicleEvent> dependabotUpgrade(JsonNode payload) {
        JsonNode pr = payload.path("pull_request");
        if (!"closed".equals(text(payload, "action")) || !pr.path("merged").asBoolean(false)
                || !DEPENDABOT.equals(text(pr.path("user"), "login"))) {
            return Optional.empty();
        }
        var bump = BUMP.matcher(String.valueOf(text(pr, "title")));
        if (!bump.find()) {
            return Optional.empty();
        }
        String artifact = bump.group(1);
        String from = bump.group(2);
        String to = bump.group(3);
        var component = artifact.contains("spring-boot") ? EventDetails.Component.SPRING_BOOT
                : EventDetails.Component.DEPENDENCY;
        var details = new EventDetails.UpgradeDetails(component, artifact, from, to, track(to), text(pr, "html_url"));
        Repository repository = Repository.of(payload);
        return Optional.of(event(key("pull_request", pr.path("id").asString(), "merged"), instant(pr, "merged_at"),
                repository, Category.UPGRADE, "Upgraded " + artifact + " from " + from + " to " + to,
                repository.isPrivate() ? Visibility.GITHUB_AUTH : Visibility.PUBLIC, details));
    }

    static EventDetails.Track track(String version) {
        String upper = version.toUpperCase(Locale.ROOT);
        if (upper.matches(".*[.-]RC\\d*.*")) {
            return EventDetails.Track.RC;
        }
        if (upper.matches(".*[.-]M\\d+.*")) {
            return EventDetails.Track.MILESTONE;
        }
        if (upper.matches(".*[.+-]EA.*")) {
            return EventDetails.Track.EA;
        }
        return EventDetails.Track.GA;
    }

    private ChronicleEvent event(String id, Instant timestamp, Repository repository, Category category,
            String summary, Visibility visibility, EventDetails details) {
        return new ChronicleEvent(id, timestamp, properties.domainFor(repository.fullName()), repository.fullName(),
                category, summary.length() > MAX_SUMMARY ? summary.substring(0, MAX_SUMMARY) : summary, visibility,
                SOURCE, details);
    }

    private static String key(String... parts) {
        return UUID.nameUUIDFromBytes(("github:" + String.join(":", parts)).getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    private static @Nullable String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    private static @Nullable Instant instantOrNull(JsonNode node, String field) {
        String value = text(node, field);
        try {
            return value == null ? null : Instant.parse(value);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Instant instant(JsonNode node, String field) {
        Instant value = instantOrNull(node, field);
        return value == null ? Instant.now() : value;
    }

    private record Repository(String id, String fullName, boolean isPrivate) {

        static Repository of(JsonNode payload) {
            JsonNode repository = payload.path("repository");
            String fullName = text(repository, "full_name");
            if (fullName == null) {
                throw new IllegalArgumentException("Payload has no repository");
            }
            // Unknown visibility is treated as private
            return new Repository(repository.path("id").asString(), fullName,
                    !repository.path("private").isBoolean() || repository.path("private").asBoolean());
        }
    }
}
