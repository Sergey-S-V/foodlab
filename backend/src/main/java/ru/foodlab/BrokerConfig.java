package ru.foodlab;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.kafka.config.TopicBuilder;

/**
 * RabbitMQ — команды с DLQ; Kafka — упорядоченный по orderId журнал фактов.
 */
@Configuration
public class BrokerConfig {
    private static final String DEAD_EXCHANGE = "foodlab.dead";

    @Bean
    NewTopic eventsTopic() {
        return TopicBuilder.name("orders.events").partitions(6).replicas(1).build();
    }

    @Bean
    Declarables workQueues() {
        DirectExchange exchange = new DirectExchange("foodlab.work", true, false);
        DirectExchange dead = new DirectExchange(DEAD_EXCHANGE, true, false);
        Queue kitchen = QueueBuilder.durable("kitchen.jobs").deadLetterExchange(DEAD_EXCHANGE).deadLetterRoutingKey("dead").build();
        Queue courier = QueueBuilder.durable("courier.jobs").deadLetterExchange(DEAD_EXCHANGE).deadLetterRoutingKey("dead").build();
        Queue dlq = QueueBuilder.durable("foodlab.dlq").build();
        return new Declarables(exchange, dead, kitchen, courier, dlq,
                BindingBuilder.bind(kitchen).to(exchange).with("kitchen"),
                BindingBuilder.bind(courier).to(exchange).with("courier"),
                BindingBuilder.bind(dlq).to(dead).with("dead"));
    }
}
