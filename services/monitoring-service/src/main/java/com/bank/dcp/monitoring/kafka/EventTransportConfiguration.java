package com.bank.dcp.monitoring.kafka;

import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name="dcp.events.enabled",havingValue="true")
public class EventTransportConfiguration {
    @Bean("eventsKafkaTemplate")
    KafkaTemplate<String,String> eventsKafkaTemplate(@Value("${spring.kafka.bootstrap-servers:localhost:9092}") String brokers,
            @Value("${dcp.events.send-timeout-ms:5000}") int sendTimeout) {
        if(sendTimeout<100||sendTimeout>30000)throw new IllegalArgumentException("Invalid event send timeout");
        Map<String,Object> properties=new HashMap<>();
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,brokers);
        properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,StringSerializer.class);
        properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,StringSerializer.class);
        properties.put(ProducerConfig.ACKS_CONFIG,"all");
        properties.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,true);
        properties.put(ProducerConfig.MAX_BLOCK_MS_CONFIG,sendTimeout);
        properties.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,sendTimeout);
        properties.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,sendTimeout*2);
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(properties));
    }
}
