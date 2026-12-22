// 声明 RabbitMQ 主题交换机、每实例临时队列和大屏路由绑定。

package com.activityassistant.config;

import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** RabbitMQ topology for backend domain events. */
@Configuration
@EnableRabbit
public class RabbitEventConfig {
    public static final String EXCHANGE = "activity.events";
    public static final String ANALYTICS_ROUTING_KEY = "analytics.changed";

    // Spring Boot 4 默认自动配置 AMQP 1.0 客户端；项目的大屏事件仍使用经典 Spring AMQP。
    @Bean
    ConnectionFactory rabbitConnectionFactory(
            @Value("${spring.rabbitmq.host:127.0.0.1}") String host,
            @Value("${spring.rabbitmq.port:5672}") int port,
            @Value("${spring.rabbitmq.username:activity}") String username,
            @Value("${spring.rabbitmq.password:activity}") String password) {
        CachingConnectionFactory factory = new CachingConnectionFactory(host, port);
        factory.setUsername(username);
        factory.setPassword(password);
        return factory;
    }

    @Bean
    RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory) {
        return new RabbitTemplate(connectionFactory);
    }

    @Bean
    RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }

    @Bean
    SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMissingQueuesFatal(false);
        return factory;
    }

    @Bean
    TopicExchange activityEventsExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    /**
     * Every API instance gets its own temporary queue. This is intentional: every
     * instance must notify the SSE clients connected to that instance.
     */
    // 每个 API 实例使用独立队列，让每个实例都能收到通知并更新自己的 SSE 客户端。
    @Bean
    Queue analyticsEventsQueue() {
        return new AnonymousQueue();
    }

    @Bean
    Binding analyticsEventsBinding(Queue analyticsEventsQueue, TopicExchange activityEventsExchange) {
        return BindingBuilder.bind(analyticsEventsQueue)
                .to(activityEventsExchange)
                .with("analytics.#");
    }
}
