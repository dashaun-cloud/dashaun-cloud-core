package cloud.dashaun.core.dispatch.internal;

import cloud.dashaun.core.dispatch.DispatchMessage;
import cloud.dashaun.core.dispatch.FactoryDispatcher.BrokerIsolationStatus;
import cloud.dashaun.core.dispatch.SpecialistExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DispatchProperties.class)
class DispatchConfiguration {

    @Bean
    @ConditionalOnMissingBean
    SpecialistExecutor defaultSpecialistExecutor() {
        return (message, attempt) -> {
            throw new UnsupportedOperationException(
                    "Configure a SpecialistExecutor bean for specialist role " + message.specialist());
        };
    }

    @Bean
    @ConditionalOnProperty(name = "factory.dispatch.broker.enabled", havingValue = "false", matchIfMissing = true)
    OutboxTransport directOnlyOutboxTransport(DispatchProperties properties) {
        return new OutboxTransport() {
            @Override
            public BrokerIsolationStatus isolationStatus() {
                return BrokerIsolationPolicy.evaluate(
                        false,
                        properties.broker().requireIsolatedVhost(),
                        properties.broker().expectedVhost(),
                        properties.broker().expectedUsername());
            }

            @Override
            public void publish(DispatchMessage message) {
                throw new UnsupportedOperationException("RabbitMQ transport is disabled");
            }

            @Override
            public void publishDeadLetter(DispatchMessage message, String error) {
                // Direct mode stores dead-lettered messages in PostgreSQL factory_dispatch_outbox.
            }
        };
    }
}
