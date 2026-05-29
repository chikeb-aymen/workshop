package com.workshop.saga.after.payment.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
    public Queue paymentCommandsQueue() {
        return QueueBuilder.durable("payment.commands").build();
    }

    @Bean
    public Binding paymentCommandsBinding() {
        return BindingBuilder
                .bind(paymentCommandsQueue())
                .to(sagaCommandsExchange())
                .with("payment.charge");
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
