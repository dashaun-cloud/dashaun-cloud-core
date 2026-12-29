package cloud.dashaun.core.chronicle;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

public sealed interface EventDetails {

    record UpgradeDetails(@NotNull Component component, @Nullable String artifact, @Nullable String fromVersion,
            @Nullable String toVersion, @NotNull Track track, @Nullable String prUrl) implements EventDetails {}

    record SecurityDetails(@NotBlank String cveId, @Nullable String severity, @NotNull SecurityStatus status,
            @Nullable Instant publishedAt, @Nullable Instant resolvedAt, @NotBlank String affectedArtifact,
            @Nullable String runningVersion, @Nullable String sbomRef) implements EventDetails {}

    record RestageDetails(@Nullable String foundation, @NotNull RestageTrigger trigger, @Nullable String oldBuildpack,
            @Nullable String newBuildpack, @PositiveOrZero @Nullable Long downtimeMs) implements EventDetails {}

    record FeatureDetails(@Nullable String springProject, @Nullable String module, @Nullable String feature,
            @Nullable String agent, @Nullable String prUrl) implements EventDetails {}

    record ChaosDetails(@Nullable String experiment, @Nullable String targetFoundation,
            @PositiveOrZero @Nullable Long durationSeconds, @PositiveOrZero @Nullable Long requestsDropped,
            @PositiveOrZero @Nullable Double p99LatencyMs) implements EventDetails {}

    record LaunchDetails(@Nullable String event, @Nullable String version, @Nullable String foundation,
            @Nullable String initialBootVersion, @Nullable String initialJvmVersion, @Nullable String liveUrl)
            implements EventDetails {}

    record ReleaseDetails(@NotBlank String version, @Nullable String tag, @Nullable Boolean prerelease,
            @Nullable String releaseUrl, @Nullable String sbomUrl) implements EventDetails {}

    record FactoryOutcomeDetails(
            @NotBlank String jobId,
            @NotBlank String outcome,
            @Nullable String baseSha,
            @Nullable String headSha,
            @Nullable String mergeCommitSha,
            @Nullable String recoveryCommitSha,
            @Nullable Integer prNumber,
            @Nullable String prUrl,
            @Nullable String deploymentUrl,
            @Nullable String liveUrl,
            @Nullable List<String> passedChecks,
            @Nullable List<String> failedChecks) implements EventDetails {}

    enum Component {
        @JsonProperty("spring-boot") SPRING_BOOT,
        @JsonProperty("jvm") JVM,
        @JsonProperty("buildpack") BUILDPACK,
        @JsonProperty("stemcell") STEMCELL,
        @JsonProperty("dependency") DEPENDENCY
    }

    enum Track { GA, MILESTONE, RC, EA }

    enum SecurityStatus { DETECTED, PR_OPENED, PATCHED, AVOIDED }

    enum RestageTrigger { BUILDPACK_UPDATE, STEMCELL_UPDATE, JDK_PATCH }
}
