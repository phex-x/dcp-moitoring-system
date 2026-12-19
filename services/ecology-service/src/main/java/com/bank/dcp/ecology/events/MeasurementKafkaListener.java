package com.bank.dcp.ecology.events;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="dcp.events.enabled",havingValue="true")
public class MeasurementKafkaListener {
    private final MeasurementReadModelService readModel;
    public MeasurementKafkaListener(MeasurementReadModelService readModel){this.readModel=readModel;}
    @KafkaListener(topics=MeasurementReadModelService.TOPIC,groupId="dcp-ecology-measurements-v1",
            containerFactory="eventsKafkaListenerContainerFactory")
    public void receive(String value){readModel.accept(value);}
}
