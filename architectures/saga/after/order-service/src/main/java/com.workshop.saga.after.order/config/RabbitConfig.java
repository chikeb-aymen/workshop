package com.workshop.saga.after.order.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ topology:
 *
 * saga.commands (topic exchange)
 *   routing key "inventory.reserve" → queue "inventory.commands"
 *   routing key "inventory.release" → queue "inventory.commands"
 *   routing key "payment.charge"    → queue "payment.commands"
 *
 * saga.replies (topic exchange)
 *   routing key "saga.reply"        → queue "order.saga.replies"
 *
 * All participant services reply to the same exchange with the same routing key.
 * The reply type is carried in the SagaReply.replyType field.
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
    public Queue sagaRepliesQueue() {
        return QueueBuilder.durable("order.saga.replies").build();
    }

    @Bean
    public Binding sagaRepliesBinding() {
        return BindingBuilder
                .bind(sagaRepliesQueue())
                .to(sagaRepliesExchange())
                .with("saga.reply");
    }

    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory,
                                         Jackson2JsonMessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        return template;
    }
}
