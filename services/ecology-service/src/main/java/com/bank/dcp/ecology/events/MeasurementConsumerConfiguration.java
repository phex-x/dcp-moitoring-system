package com.bank.dcp.ecology.events;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableKafka
@ConditionalOnProperty(name="dcp.events.enabled",havingValue="true")
public class MeasurementConsumerConfiguration {
    public static final String DLT=MeasurementReadModelService.TOPIC+".DLT";
    @Bean("eventsKafkaListenerContainerFactory")
    ConcurrentKafkaListenerContainerFactory<String,String> eventsKafkaListenerContainerFactory(
            @Value("${spring.kafka.bootstrap-servers:localhost:9092}") String brokers,
            @Value("${dcp.events.send-timeout-ms:5000}") int sendTimeout,
            @Qualifier("eventsKafkaTemplate") KafkaTemplate<String,String> kafka) {
        Map<String,Object> properties=new HashMap<>();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,brokers);
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,false);
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
        properties.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG,50);
        properties.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG,300000);
        var factory=new ConcurrentKafkaListenerContainerFactory<String,String>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(properties));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        var recoverer=new DeadLetterPublishingRecoverer(kafka,(record,error)->new TopicPartition(DLT,record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        recoverer.setWaitForSendResultTimeout(Duration.ofMillis(sendTimeout));
        recoverer.setThrowIfNoDestinationReturned(true);
        recoverer.setLogRecoveryRecord(false);
        var errors=new DefaultErrorHandler(recoverer,new FixedBackOff(250L,2L));
        // If the recoverer cannot confirm DLT delivery, it throws and this record is sought again.
        errors.setResetStateOnRecoveryFailure(true);
        factory.setCommonErrorHandler(errors);
        return factory;
    }
}
