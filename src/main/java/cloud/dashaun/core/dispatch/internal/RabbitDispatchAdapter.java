package cloud.dashaun.core.dispatch.internal;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import cloud.dashaun.core.dispatch.DispatchMessage;
import cloud.dashaun.core.dispatch.FactoryDispatcher;
import cloud.dashaun.core.dispatch.FactoryDispatcher.BrokerIsolationStatus;
import cloud.dashaun.core.dispatch.FactoryDispatcher.ProcessOutcome;
import cloud.dashaun.core.dispatch.FactoryDispatcher.ProcessResult;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "factory.dispatch.broker.enabled", havingValue = "true")
class RabbitDispatchAdapter {

    static final String SPECIALIST_EXCHANGE = "factory.specialist.exchange";
    static final String WORK_QUEUE = "factory.specialist.work";
    static final String DLX_EXCHANGE = "factory.specialist.dlx";
    static final String DLQ_QUEUE = "factory.specialist.dlq";
    static final String DLQ_ROUTING_KEY = "factory.specialist.dlq";

    @Bean
    TopicExchange factorySpecialistExchange() {
        return new TopicExchange(SPECIALIST_EXCHANGE, true, false);
    }

    @Bean
    DirectExchange factorySpecialistDlx() {
        return new DirectExchange(DLX_EXCHANGE, true, false);
    }

    @Bean
    Queue factorySpecialistDlq() {
        return QueueBuilder.durable(DLQ_QUEUE).build();
    }

    @Bean
    Binding factorySpecialistDlqBinding(Queue factorySpecialistDlq, DirectExchange factorySpecialistDlx) {
        return BindingBuilder.bind(factorySpecialistDlq).to(factorySpecialistDlx).with(DLQ_ROUTING_KEY);
    }

    @Bean
    Queue factorySpecialistWorkQueue() {
        return QueueBuilder.durable(WORK_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    Binding factorySpecialistWorkBinding(Queue factorySpecialistWorkQueue, TopicExchange factorySpecialistExchange) {
        return BindingBuilder.bind(factorySpecialistWorkQueue).to(factorySpecialistExchange).with("factory.specialist.#");
    }

    @Bean
    OutboxTransport rabbitOutboxTransport(
            RabbitTemplate rabbitTemplate,
            ConnectionFactory connectionFactory,
            DispatchProperties properties,
            JsonMapper json) {
        return new OutboxTransport() {
            @Override
            public BrokerIsolationStatus isolationStatus() {
                return BrokerIsolationPolicy.evaluate(
                        properties.broker().enabled(),
                        properties.broker().requireIsolatedVhost(),
                        connectionFactory.getVirtualHost(),
                        connectionFactory.getUsername());
            }

            @Override
            public void publish(DispatchMessage message) {
                BrokerIsolationPolicy.requireIsolated(isolationStatus());
                byte[] body = json.writeValueAsBytes(Map.of(
                        "outboxId", message.id(),
                        "dedupeKey", message.dedupeKey(),
                        "jobId", message.jobId(),
                        "specialist", message.specialist().name(),
                        "eventType", message.eventType(),
                        "correlationId", message.correlationId()));
                Message amqp = MessageBuilder.withBody(body)
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .setMessageId(message.id())
                        .setCorrelationId(message.correlationId())
                        .setType(message.eventType())
                        .build();
                rabbitTemplate.send(SPECIALIST_EXCHANGE, message.specialist().routingKey(), amqp);
            }

            @Override
            public void publishDeadLetter(DispatchMessage message, String error) {
                BrokerIsolationPolicy.requireIsolated(isolationStatus());
                byte[] body = json.writeValueAsBytes(Map.of(
                        "outboxId", message.id(),
                        "dedupeKey", message.dedupeKey(),
                        "jobId", message.jobId(),
                        "specialist", message.specialist().name(),
                        "correlationId", message.correlationId(),
                        "attempts", message.attempts(),
                        "error", error));
                Message amqp = MessageBuilder.withBody(body)
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                        .setMessageId(message.id())
                        .setCorrelationId(message.correlationId())
                        .build();
                rabbitTemplate.send(DLX_EXCHANGE, DLQ_ROUTING_KEY, amqp);
            }
        };
    }

    @Component
    @ConditionalOnProperty(name = "factory.dispatch.broker.enabled", havingValue = "true")
    static class RabbitWorkConsumer {

        private final FactoryDispatcher dispatcher;
        private final JsonMapper json;

        RabbitWorkConsumer(@Lazy FactoryDispatcher dispatcher, JsonMapper json) {
            this.dispatcher = dispatcher;
            this.json = json;
        }

        @RabbitListener(queues = WORK_QUEUE)
        void onMessage(Message message) {
            String raw = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode node = json.readTree(raw);
            String outboxId = node.path("outboxId").asString("");
            if (outboxId.isBlank()) {
                return;
            }
            ProcessResult result = dispatcher.processMessage(outboxId, "rabbitmq-worker");
            if (result.outcome() == ProcessOutcome.DEAD_LETTERED) {
                // Dead-letter payload was already published to DLX and recorded in PostgreSQL.
            }
        }
    }
}
