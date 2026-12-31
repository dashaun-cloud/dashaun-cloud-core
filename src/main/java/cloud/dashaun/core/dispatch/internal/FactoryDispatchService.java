package cloud.dashaun.core.dispatch.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import cloud.dashaun.core.dispatch.DispatchMessage;
import cloud.dashaun.core.dispatch.DispatchMessage.DispatchMode;
import cloud.dashaun.core.dispatch.DispatchMessage.Status;
import cloud.dashaun.core.dispatch.FactoryDispatcher;
import cloud.dashaun.core.dispatch.RoutedSpecialist;
import cloud.dashaun.core.dispatch.SpecialistExecutor;
import cloud.dashaun.core.jobs.FactoryJobs;
import cloud.dashaun.core.jobs.JobNotFoundException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class FactoryDispatchService implements FactoryDispatcher {

    private final FactoryJobs jobs;
    private final DispatchStore store;
    private final OutboxTransport transport;
    private final List<RoutedSpecialist> handlers;
    private final SpecialistExecutor executor;
    private final DispatchProperties properties;
    private final TransactionTemplate tx;
    private final Clock clock;

    FactoryDispatchService(
            FactoryJobs jobs,
            DispatchStore store,
            OutboxTransport transport,
            List<RoutedSpecialist> handlers,
            SpecialistExecutor executor,
            DispatchProperties properties,
            TransactionTemplate tx,
            Clock clock) {
        this.jobs = jobs;
        this.store = store;
        this.transport = transport;
        this.handlers = List.copyOf(handlers);
        this.executor = executor;
        this.properties = properties;
        this.tx = tx;
        this.clock = clock;
    }

    @Override
    public EnqueueResult enqueue(DispatchRequest request) {
        return requireNonNull(tx.execute(status -> {
            jobs.findById(request.jobId()).orElseThrow(() -> new JobNotFoundException(request.jobId()));
            Optional<DispatchMessage> existing = store.findByDedupeKey(request.dedupeKey());
            if (existing.isPresent()) {
                return new EnqueueResult(existing.get(), false);
            }

            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            BrokerIsolationStatus brokerStatus = transport.isolationStatus();
            DispatchMode initialMode = brokerStatus.brokerEnabled() && brokerStatus.isolated()
                    ? DispatchMode.RABBITMQ : DispatchMode.DIRECT;
            int maxAttempts = request.maxAttempts() != null ? request.maxAttempts() : properties.defaultMaxAttempts();
            DispatchMessage candidate = new DispatchMessage(
                    UUID.randomUUID().toString(),
                    request.dedupeKey(),
                    request.jobId(),
                    request.specialist(),
                    request.eventType(),
                    request.correlationId(),
                    request.payload(),
                    initialMode,
                    Status.PENDING,
                    0,
                    maxAttempts,
                    null,
                    null,
                    now,
                    null,
                    now,
                    now);
            if (store.insertIfAbsent(candidate)) {
                return new EnqueueResult(candidate, true);
            }
            DispatchMessage winner = store.findByDedupeKey(request.dedupeKey())
                    .orElseThrow(() -> new IllegalStateException("Duplicate dispatch vanished: " + request.dedupeKey()));
            return new EnqueueResult(winner, false);
        }));
    }

    @Override
    public FlushSummary flushOutbox(int batchSize) {
        if (batchSize < 1 || batchSize > 200) {
            throw new IllegalArgumentException("batchSize must be between 1 and 200");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        BrokerIsolationStatus brokerStatus = transport.isolationStatus();
        boolean useBroker = brokerStatus.brokerEnabled() && brokerStatus.isolated();

        List<String> directIds = new ArrayList<>();
        int[] counters = new int[4]; // [published, direct, deduplicated, deadLettered]

        tx.executeWithoutResult(status -> {
            List<DispatchMessage> ready = store.findReadyToFlush(now, batchSize);
            for (DispatchMessage message : ready) {
                if (store.isCompletedInDedupe(message.dedupeKey())) {
                    store.updateState(message.id(), message.dispatchMode(), Status.COMPLETED,
                            message.attempts(), message.maxAttempts(), null, null, now, null, now);
                    counters[2]++;
                    continue;
                }
                if (useBroker) {
                    try {
                        transport.publish(message);
                        store.updateState(message.id(), DispatchMode.RABBITMQ, Status.PUBLISHED,
                                message.attempts(), message.maxAttempts(), null, null, now, null, now);
                        counters[0]++;
                    } catch (RuntimeException ex) {
                        if (!properties.fallbackToDirectOnBrokerFailure()) {
                            throw ex;
                        }
                        store.updateState(message.id(), DispatchMode.DIRECT, Status.PENDING,
                                message.attempts(), message.maxAttempts(), null, null, now,
                                "Broker unavailable; direct fallback: " + ex.getMessage(), now);
                        directIds.add(message.id());
                    }
                } else {
                    store.updateState(message.id(), DispatchMode.DIRECT, Status.PENDING,
                            message.attempts(), message.maxAttempts(), null, null, now, null, now);
                    directIds.add(message.id());
                }
            }
        });

        for (String id : directIds) {
            ProcessResult result = processMessage(id, "direct-fallback");
            switch (result.outcome()) {
                case COMPLETED, RETRY_SCHEDULED -> counters[1]++;
                case DEDUPLICATED -> counters[2]++;
                case DEAD_LETTERED, ALREADY_DEAD_LETTERED -> counters[3]++;
                case LEASE_HELD_BY_OTHER -> {
                }
            }
        }
        return new FlushSummary(counters[0], counters[1], counters[2], counters[3]);
    }

    @Override
    public ProcessResult processMessage(String outboxId, String workerId) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId must not be blank");
        }
        String trimmedWorker = workerId.trim();

        ClaimAttempt claim = requireNonNull(tx.execute(status -> {
            DispatchMessage current = store.findByIdForUpdate(outboxId)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown dispatch outbox id: " + outboxId));
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

            if (current.status() == Status.COMPLETED || store.isCompletedInDedupe(current.dedupeKey())) {
                if (current.status() != Status.COMPLETED) {
                    store.updateState(current.id(), current.dispatchMode(), Status.COMPLETED,
                            current.attempts(), current.maxAttempts(), null, null, now, null, now);
                }
                return new ClaimAttempt(null, new ProcessResult(outboxId, ProcessOutcome.DEDUPLICATED, current.attempts(), null));
            }
            if (current.status() == Status.DEAD_LETTERED) {
                return new ClaimAttempt(null, new ProcessResult(
                        outboxId, ProcessOutcome.ALREADY_DEAD_LETTERED, current.attempts(), current.lastError()));
            }
            if (current.status() == Status.IN_FLIGHT
                    && current.leaseExpiresAt() != null
                    && current.leaseExpiresAt().isAfter(now)
                    && current.workerId() != null
                    && !current.workerId().equals(trimmedWorker)) {
                return new ClaimAttempt(null, new ProcessResult(
                        outboxId, ProcessOutcome.LEASE_HELD_BY_OTHER, current.attempts(), current.lastError()));
            }

            int nextAttempt = current.attempts() + 1;
            Instant leaseExpires = now.plus(properties.leaseDuration());
            store.updateState(
                    current.id(),
                    current.dispatchMode(),
                    Status.IN_FLIGHT,
                    nextAttempt,
                    current.maxAttempts(),
                    trimmedWorker,
                    leaseExpires,
                    now,
                    current.lastError(),
                    now);
            DispatchMessage leased = new DispatchMessage(
                    current.id(),
                    current.dedupeKey(),
                    current.jobId(),
                    current.specialist(),
                    current.eventType(),
                    current.correlationId(),
                    current.payload(),
                    current.dispatchMode(),
                    Status.IN_FLIGHT,
                    nextAttempt,
                    current.maxAttempts(),
                    trimmedWorker,
                    leaseExpires,
                    now,
                    current.lastError(),
                    current.createdAt(),
                    now);
            return new ClaimAttempt(leased, null);
        }));

        if (claim.shortCircuit() != null) {
            return claim.shortCircuit();
        }
        DispatchMessage leased = requireNonNull(claim.leased());

        try {
            var job = jobs.findById(leased.jobId()).orElseThrow(() -> new JobNotFoundException(leased.jobId()));
            RoutedSpecialist.dispatch(handlers, executor, job, leased, leased.attempts());
        } catch (RuntimeException ex) {
            String error = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            ProcessResult failure = requireNonNull(tx.execute(status -> {
                Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
                if (leased.attempts() >= leased.maxAttempts()) {
                    store.updateState(leased.id(), leased.dispatchMode(), Status.DEAD_LETTERED,
                            leased.attempts(), leased.maxAttempts(), null, null, now, error, now);
                    return new ProcessResult(leased.id(), ProcessOutcome.DEAD_LETTERED, leased.attempts(), error);
                }
                Instant nextAttemptAt = now.plus(properties.retryBackoff());
                store.updateState(leased.id(), leased.dispatchMode(), Status.RETRY_SCHEDULED,
                        leased.attempts(), leased.maxAttempts(), null, null, nextAttemptAt, error, now);
                return new ProcessResult(leased.id(), ProcessOutcome.RETRY_SCHEDULED, leased.attempts(), error);
            }));
            if (failure.outcome() == ProcessOutcome.DEAD_LETTERED && leased.dispatchMode() == DispatchMode.RABBITMQ) {
                try {
                    transport.publishDeadLetter(leased, error);
                } catch (RuntimeException ignored) {
                    // Durable PostgreSQL DEAD_LETTERED row remains authoritative even if broker is down.
                }
            }
            return failure;
        }

        return requireNonNull(tx.execute(status -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            store.recordDedupeCompletion(
                    leased.dedupeKey(), leased.id(), leased.jobId(), leased.specialist(), trimmedWorker, now);
            store.updateState(leased.id(), leased.dispatchMode(), Status.COMPLETED,
                    leased.attempts(), leased.maxAttempts(), null, null, now, null, now);
            return new ProcessResult(leased.id(), ProcessOutcome.COMPLETED, leased.attempts(), null);
        }));
    }

    @Override
    public int reclaimExpiredLeases(Instant now) {
        Instant truncatedNow = now.truncatedTo(ChronoUnit.MICROS);
        return requireNonNull(tx.execute(status -> {
            List<DispatchMessage> expired = store.findExpiredInFlight(truncatedNow);
            for (DispatchMessage message : expired) {
                if (store.isCompletedInDedupe(message.dedupeKey())) {
                    store.updateState(message.id(), message.dispatchMode(), Status.COMPLETED,
                            message.attempts(), message.maxAttempts(), null, null, truncatedNow, null, truncatedNow);
                } else if (message.attempts() >= message.maxAttempts()) {
                    store.updateState(message.id(), message.dispatchMode(), Status.DEAD_LETTERED,
                            message.attempts(), message.maxAttempts(), null, null, truncatedNow,
                            "Worker lease expired after max attempts", truncatedNow);
                } else {
                    store.updateState(message.id(), message.dispatchMode(), Status.RETRY_SCHEDULED,
                            message.attempts(), message.maxAttempts(), null, null, truncatedNow,
                            "Worker lease expired; scheduled for replay", truncatedNow);
                }
            }
            return expired.size();
        }));
    }

    @Override
    public DispatchMessage replayDeadLettered(String outboxId, int additionalAttempts) {
        if (additionalAttempts < 1 || additionalAttempts > 5) {
            throw new IllegalArgumentException("additionalAttempts must be between 1 and 5");
        }
        return requireNonNull(tx.execute(status -> {
            DispatchMessage current = store.findByIdForUpdate(outboxId)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown dispatch outbox id: " + outboxId));
            if (current.status() != Status.DEAD_LETTERED) {
                throw new IllegalStateException("Cannot replay message in state " + current.status());
            }
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            int newMax = current.attempts() + additionalAttempts;
            store.updateState(current.id(), current.dispatchMode(), Status.PENDING,
                    current.attempts(), newMax, null, null, now, "Replayed from dead-letter queue", now);
            return store.findById(outboxId).orElseThrow();
        }));
    }

    @Override
    public Optional<DispatchMessage> findById(String outboxId) {
        return store.findById(outboxId);
    }

    @Override
    public List<DispatchMessage> findByJobId(String jobId) {
        return store.findByJobId(jobId);
    }

    @Override
    public BrokerIsolationStatus checkBrokerIsolation() {
        return transport.isolationStatus();
    }

    private static <T> T requireNonNull(@Nullable T value) {
        if (value == null) {
            throw new IllegalStateException("Transaction returned null");
        }
        return value;
    }

    private record ClaimAttempt(@Nullable DispatchMessage leased, @Nullable ProcessResult shortCircuit) {
    }
}
