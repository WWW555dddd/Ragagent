package org.example.testrag.config;

import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.example.testrag.common.mq.producer.DelegatingTransactionListener;
import org.example.testrag.common.mq.producer.MessageQueueProducer;
import org.example.testrag.common.mq.producer.RocketMQProducerAdapter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ 消息队列自动装配配置
 */
@Configuration
public class RocketMQAutoConfiguration {

    @Bean
    public DelegatingTransactionListener delegatingTransactionListener() {
        return new DelegatingTransactionListener();
    }

    @Bean
    public MessageQueueProducer messageQueueProducer(RocketMQTemplate rocketMQTemplate,
                                                     DelegatingTransactionListener transactionListener) {
        return new RocketMQProducerAdapter(rocketMQTemplate, transactionListener);
    }
}
