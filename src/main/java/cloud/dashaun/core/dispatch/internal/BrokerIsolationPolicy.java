package cloud.dashaun.core.dispatch.internal;

import java.util.Locale;
import java.util.Set;

import cloud.dashaun.core.dispatch.BrokerIsolationException;
import cloud.dashaun.core.dispatch.FactoryDispatcher.BrokerIsolationStatus;
import org.jspecify.annotations.Nullable;

final class BrokerIsolationPolicy {

    private static final Set<String> DISALLOWED_SHARED_USERS = Set.of("guest", "kansei", "admin", "root");

    private BrokerIsolationPolicy() {
    }

    static BrokerIsolationStatus evaluate(
            boolean brokerEnabled,
            boolean requireIsolatedVhost,
            @Nullable String actualVhost,
            @Nullable String actualUsername) {
        String vhost = actualVhost == null ? "" : actualVhost.trim();
        String user = actualUsername == null ? "" : actualUsername.trim();
        if (!brokerEnabled) {
            return new BrokerIsolationStatus(false, false, vhost, user, "RabbitMQ dispatch disabled; using direct dispatch");
        }
        if (!requireIsolatedVhost) {
            return new BrokerIsolationStatus(true, true, vhost, user, "Broker isolation check relaxed by configuration");
        }
        if (vhost.isBlank() || "/".equals(vhost)) {
            return new BrokerIsolationStatus(true, false, vhost, user,
                    "Default or blank vhost '/' is not isolated for Factory workloads");
        }
        if (user.isBlank() || DISALLOWED_SHARED_USERS.contains(user.toLowerCase(Locale.ROOT))) {
            return new BrokerIsolationStatus(true, false, vhost, user,
                    "Shared or default RabbitMQ user '" + user + "' is not allowed for Factory dispatch");
        }
        return new BrokerIsolationStatus(true, true, vhost, user,
                "Isolated RabbitMQ vhost '" + vhost + "' verified for dedicated user '" + user + "'");
    }

    static void requireIsolated(BrokerIsolationStatus status) {
        if (!status.isolated()) {
            throw new BrokerIsolationException(status.reason());
        }
    }
}
