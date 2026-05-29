package com.workshop.saga.after.inventory.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Binds this service to the saga.commands exchange for both reserve and release commands.
 * Both routing keys point to the same queue — InventoryCommandListener handles both.
 *
 * setDefaultRequeueRejected(false): if the listener throws after all retries, the message
 * is NOT re-queued (which would loop forever). It routes to the DLQ instead.
 */
@Configuration
public class RabbitConfig {

    @Bean
    public TopicExchange sagaCommandsExchange() {
        return ExchangeBuilder.topicExchange("saga.commands").durable(true).build();
    }

    @Bean
    public TopicExchange sagaRepliesExchange() {
        return ExchangeBuilder.topicExchange("saga.replies").durable(true).build();
    }

    @Bean
    public Queue inventoryCommandsQueue() {
        return QueueBuilder.durable("inventory.commands").build();
    }

    @Bean
    public Binding reserveBinding() {
        return BindingBuilder
                .bind(inventoryCommandsQueue())
                .to(sagaCommandsExchange())
                .with("inventory.reserve");
    }

    @Bean
    public Binding releaseBinding() {
        return BindingBuilder
                .bind(inventoryCommandsQueue())
                .to(sagaCommandsExchange())
                .with("inventory.release");
    }

    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory,
            Jackson2JsonMessageConverter converter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(converter);
        factory.setDefaultRequeueRejected(false);
        return factory;
    }
}
