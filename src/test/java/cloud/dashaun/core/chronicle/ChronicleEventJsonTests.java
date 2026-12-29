package cloud.dashaun.core.chronicle;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import cloud.dashaun.core.chronicle.ChronicleEvent.Category;
import cloud.dashaun.core.chronicle.ChronicleEvent.Visibility;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ChronicleEventJsonTests {

    private static final Instant WHEN = Instant.parse("2026-12-18T12:00:00Z");

    private final JsonMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    @ParameterizedTest
    @MethodSource("details")
    void readsAndWritesTheCategoryBesideEachPayload(Category category, EventDetails details, String payload) {
        var event = new ChronicleEvent("01KCRS2D006FQZ4B19JRNXX21A", WHEN, "dashaun.group", "dashaun-group/site",
                category, "Sample change", Visibility.PUBLIC, "manual", details);
        String categoryFirst = """
                {
                  "category": "%s",
                  "id": "01KCRS2D006FQZ4B19JRNXX21A",
                  "timestamp": "2026-12-18T12:00:00Z",
                  "domain": "dashaun.group",
                  "repo": "dashaun-group/site",
                  "summary": "Sample change",
                  "visibility": "PUBLIC",
                  "source": "manual",
                  "details": %s
                }
                """.formatted(category.name(), payload);

        assertThat(json.readValue(categoryFirst, ChronicleEvent.class)).isEqualTo(event);
        String serialized = json.writeValueAsString(event);
        var tree = json.readTree(serialized);
        assertThat(tree.path("category").asString()).isEqualTo(category.name());
        assertThat(tree.path("timestamp").asString()).isEqualTo(WHEN.toString());
        assertThat(tree.path("details")).isEqualTo(json.readTree(payload));
        assertThat(json.readValue(serialized, ChronicleEvent.class)).isEqualTo(event);
    }

    static Stream<Arguments> details() {
        return Stream.of(
                Arguments.of(Category.UPGRADE,
                        new EventDetails.UpgradeDetails(EventDetails.Component.SPRING_BOOT, "spring-boot", "4.1.2",
                                "4.2.0", EventDetails.Track.GA, "https://example.com/1"),
                        """
                        {"component":"spring-boot","artifact":"spring-boot","fromVersion":"4.1.2",
                         "toVersion":"4.2.0","track":"GA","prUrl":"https://example.com/1"}
                        """),
                Arguments.of(Category.SECURITY,
                        new EventDetails.SecurityDetails("CVE-2026-12345", "HIGH", EventDetails.SecurityStatus.PATCHED,
                                WHEN, WHEN.plusSeconds(60), "example", "1.1", "sbom:1"),
                        """
                        {"cveId":"CVE-2026-12345","severity":"HIGH","status":"PATCHED","publishedAt":"2026-12-18T12:00:00Z",
                         "resolvedAt":"2026-12-18T12:01:00Z","affectedArtifact":"example","runningVersion":"1.1",
                         "sbomRef":"sbom:1"}
                        """),
                Arguments.of(Category.RESTAGE,
                        new EventDetails.RestageDetails("lab", EventDetails.RestageTrigger.BUILDPACK_UPDATE, "5.0",
                                "5.1", 5L),
                        """
                        {"foundation":"lab","trigger":"BUILDPACK_UPDATE","oldBuildpack":"5.0","newBuildpack":"5.1",
                         "downtimeMs":5}
                        """),
                Arguments.of(Category.FEATURE,
                        new EventDetails.FeatureDetails("spring-boot", "actuator", "SBOM", "scout", "https://example.com/2"),
                        """
                        {"springProject":"spring-boot","module":"actuator","feature":"SBOM","agent":"scout",
                         "prUrl":"https://example.com/2"}
                        """),
                Arguments.of(Category.CHAOS, new EventDetails.ChaosDetails("traffic", "lab", 20L, 10L, 45.5),
                        """
                        {"experiment":"traffic","targetFoundation":"lab","durationSeconds":20,"requestsDropped":10,
                         "p99LatencyMs":45.5}
                        """),
                Arguments.of(Category.LAUNCH,
                        new EventDetails.LaunchDetails("launch", "0.1.5", "lab", "4.2.0", "25", "https://dashaun.group"),
                        """
                        {"event":"launch","version":"0.1.5","foundation":"lab","initialBootVersion":"4.2.0",
                         "initialJvmVersion":"25","liveUrl":"https://dashaun.group"}
                        """),
                Arguments.of(Category.RELEASE,
                        new EventDetails.ReleaseDetails("1.2.0", "v1.2.0", false, "https://example.com/r",
                                "https://example.com/r.cdx.json"),
                        """
                        {"version":"1.2.0","tag":"v1.2.0","prerelease":false,"releaseUrl":"https://example.com/r",
                         "sbomUrl":"https://example.com/r.cdx.json"}
                        """),
                Arguments.of(Category.FACTORY,
                        new EventDetails.FactoryOutcomeDetails(
                                "job-123",
                                "VERIFIED",
                                "1111111111111111111111111111111111111111",
                                "2222222222222222222222222222222222222222",
                                "3333333333333333333333333333333333333333",
                                null,
                                5,
                                "https://github.com/dashaun/dashaun-hugo-src/pull/5",
                                "https://github.com/dashaun/dashaun-hugo-src/actions/runs/52460806464",
                                "https://dashaun.com/",
                                List.of("hugo-build", "menu-links", "smoke-http"),
                                List.of()),
                        """
                        {"jobId":"job-123","outcome":"VERIFIED",
                         "baseSha":"1111111111111111111111111111111111111111",
                         "headSha":"2222222222222222222222222222222222222222",
                         "mergeCommitSha":"3333333333333333333333333333333333333333",
                         "recoveryCommitSha":null,"prNumber":5,
                         "prUrl":"https://github.com/dashaun/dashaun-hugo-src/pull/5",
                         "deploymentUrl":"https://github.com/dashaun/dashaun-hugo-src/actions/runs/52460806464",
                         "liveUrl":"https://dashaun.com/",
                         "passedChecks":["hugo-build","menu-links","smoke-http"],
                         "failedChecks":[]}
                        """));
    }
}
