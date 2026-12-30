package cloud.dashaun.core.dispatch.internal;

import cloud.dashaun.core.dispatch.DispatchMessage;
import cloud.dashaun.core.dispatch.FactoryDispatcher.BrokerIsolationStatus;

interface OutboxTransport {

    BrokerIsolationStatus isolationStatus();

    void publish(DispatchMessage message);

    void publishDeadLetter(DispatchMessage message, String error);
}
