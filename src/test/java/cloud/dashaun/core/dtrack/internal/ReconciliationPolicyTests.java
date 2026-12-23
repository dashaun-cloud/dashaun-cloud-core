package cloud.dashaun.core.dtrack.internal;

import java.time.Instant;
import java.util.List;

import cloud.dashaun.core.dtrack.internal.ReconciliationPolicy.Decision;
import cloud.dashaun.core.dtrack.internal.ReconciliationPolicy.Deployment;
import cloud.dashaun.core.dtrack.internal.ReconciliationPolicy.Release;
import cloud.dashaun.core.dtrack.internal.ReconciliationPolicy.Status;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

class ReconciliationPolicyTests {

    private final ReconciliationPolicy policy = new ReconciliationPolicy();

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant T1 = T0.plusSeconds(3600);
    private static final Instant T2 = T0.plusSeconds(7200);
    private static final Instant T3 = T0.plusSeconds(10800);

    @Test
    void keepsProductionVersion() {
        var decisions = policy.decide(List.of("1.0", "1.1"),
                List.of(new Release("1.0", T0), new Release("1.1", T1)),
                List.of(new Deployment("1.1", T2, "tetsube")));

        assertThat(decisions).extracting(Decision::version, Decision::status).containsExactlyInAnyOrder(
                tuple("1.0", Status.STALE),
                tuple("1.1", Status.KEEP_PRODUCTION));
    }

    @Test
    void keepsInFlightVersionReleasedAfterLatestDeploy() {
        // 1.0 is still what runs on tetsube (deployed at T1); 1.1 was released at T2 but never deployed
        var decisions = policy.decide(List.of("1.0", "1.1"),
                List.of(new Release("1.0", T0), new Release("1.1", T2)),
                List.of(new Deployment("1.0", T1, "tetsube")));

        assertThat(decisions).extracting(Decision::version, Decision::status).containsExactlyInAnyOrder(
                tuple("1.0", Status.KEEP_PRODUCTION),
                tuple("1.1", Status.KEEP_IN_FLIGHT));
    }

    @Test
    void keepsEverythingWhenNoDeploymentEvidence() {
        var decisions = policy.decide(List.of("1.0", "1.1"),
                List.of(new Release("1.0", T0), new Release("1.1", T1)), List.of());

        assertThat(decisions).extracting(Decision::status).containsOnly(Status.KEEP_NO_DEPLOY);
    }

    @Test
    void keepsVersionWithoutReleaseEvidence() {
        // 1.0 is production on tetsube; "unknown" exists in DT but has no RELEASE event, so it is never touched
        var decisions = policy.decide(List.of("1.0", "unknown"),
                List.of(new Release("1.0", T0)), List.of(new Deployment("1.0", T1, "tetsube")));

        assertThat(decisions).extracting(Decision::version, Decision::status).containsExactlyInAnyOrder(
                tuple("1.0", Status.KEEP_PRODUCTION),
                tuple("unknown", Status.KEEP_NO_EVIDENCE));
    }

    @Test
    void rollbackMakesNewerVersionStale() {
        // 1.1 released and deployed, then 1.0 redeployed (rollback): 1.0 is production again, 1.1 is stale
        var decisions = policy.decide(List.of("1.0", "1.1"),
                List.of(new Release("1.0", T0), new Release("1.1", T1)),
                List.of(new Deployment("1.1", T2, "tetsube"), new Deployment("1.0", T3, "tetsube")));

        assertThat(decisions).extracting(Decision::version, Decision::status).containsExactlyInAnyOrder(
                tuple("1.0", Status.KEEP_PRODUCTION),
                tuple("1.1", Status.STALE));
    }

    @Test
    void multiFoundationKeepsVersionInFlightOnAnyFoundation() {
        // Released after kintsugi's last deploy but before tetsube's: still in flight on tetsube
        var decisions = policy.decide(List.of("1.0", "1.1"),
                List.of(new Release("1.0", T0), new Release("1.1", T1)),
                List.of(new Deployment("1.0", T0, "kintsugi"), new Deployment("1.0", T2, "tetsube")));

        assertThat(decisions).extracting(Decision::version, Decision::status).containsExactlyInAnyOrder(
                tuple("1.0", Status.KEEP_PRODUCTION),
                tuple("1.1", Status.KEEP_IN_FLIGHT));
    }

    @Test
    void sameInstantReleaseIsInFlight() {
        // 1.1 released at the exact instant of the latest deploy: conservatively in flight, not stale
        var decisions = policy.decide(List.of("1.0", "1.1"),
                List.of(new Release("1.0", T0), new Release("1.1", T1)),
                List.of(new Deployment("1.0", T1, "tetsube")));

        assertThat(decisions).extracting(Decision::version, Decision::status).containsExactlyInAnyOrder(
                tuple("1.0", Status.KEEP_PRODUCTION),
                tuple("1.1", Status.KEEP_IN_FLIGHT));
    }

    @Test
    void newestReleasePerVersionWins() {
        // Two RELEASE events for 1.0; the newest (T2) is after the latest deploy (T1), so 1.0 is
        // production AND its newest release keeps it in flight if it ever stops being production.
        var decisions = policy.decide(List.of("1.0"),
                List.of(new Release("1.0", T0), new Release("1.0", T2)),
                List.of(new Deployment("1.0", T1, "tetsube")));

        assertThat(decisions).singleElement().satisfies(decision -> {
            assertThat(decision.status()).isEqualTo(Status.KEEP_PRODUCTION);
            assertThat(decision.note()).contains("production on");
        });
    }
}
