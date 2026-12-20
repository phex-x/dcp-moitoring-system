package com.bank.dcp.ecology.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@SpringBootTest(classes=KafkaDeliveryIntegrationTest.App.class,webEnvironment=SpringBootTest.WebEnvironment.NONE,
        properties={"spring.data.jpa.repositories.enabled=false","spring.liquibase.enabled=false","spring.sql.init.mode=always",
                "spring.sql.init.schema-locations=classpath:db/changelog/sql/migration/006-events.sql",
                "dcp.events.enabled=true","dcp.events.publish-delay-ms=3600000","dcp.events.send-timeout-ms=1000"})
class KafkaDeliveryIntegrationTest {
    @Container static PostgreSQLContainer<?> db=new PostgreSQLContainer<>("postgres:17-alpine");
    @Container static KafkaContainer broker=new KafkaContainer("apache/kafka:4.1.1")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE","false");
    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude=HibernateJpaAutoConfiguration.class)
    @Import({EventTransportConfiguration.class,MeasurementConsumerConfiguration.class,MeasurementKafkaListener.class,
            MeasurementReadModelService.class,com.bank.dcp.ecology.common.EcologyReadCache.class,EcologyEventOutbox.class,EventOutboxPublisher.class})
    static class App {}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) throws Exception {
        r.add("spring.datasource.url",db::getJdbcUrl);r.add("spring.datasource.username",db::getUsername);r.add("spring.datasource.password",db::getPassword);
        r.add("spring.kafka.bootstrap-servers",broker::getBootstrapServers);
        try(var admin=admin()){
            admin.createTopics(List.of(new NewTopic(MeasurementReadModelService.TOPIC,1,(short)1),
                    new NewTopic(MeasurementConsumerConfiguration.DLT,1,(short)1),
                    new NewTopic(EcologyEventOutbox.INVENTORY_TOPIC,1,(short)1))).all().get(30,TimeUnit.SECONDS);
        }
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired MeasurementReadModelService model;
    @Autowired EcologyEventOutbox outbox;
    @Autowired EventOutboxPublisher publisher;
    @Autowired PlatformTransactionManager manager;
    @Autowired @Qualifier("eventsKafkaTemplate") KafkaTemplate<String,String> kafka;
    @BeforeEach void clear(){jdbc.execute("truncate event_inbox,monitoring_server_latest,ecology_outbox_events");}
    private static Admin admin(){return Admin.create(Map.of("bootstrap.servers",broker.getBootstrapServers(),"default.api.timeout.ms",10000,"request.timeout.ms",10000));}
    private ObjectNode event(UUID eventId,UUID server,Instant measured){
        var e=json.createObjectNode();e.put("eventId",eventId.toString()).put("eventType",MeasurementReadModelService.TOPIC)
                .put("eventVersion",1).put("occurredAt",Instant.now().toString()).put("producer","monitoring-service")
                .put("correlationId","integration-test").putNull("causationId");
        e.putObject("payload").put("measurementId",UUID.randomUUID().toString()).put("serverId",server.toString())
                .put("sourceId",UUID.randomUUID().toString()).put("dataCenterId",UUID.randomUUID().toString())
                .put("rackId",UUID.randomUUID().toString()).put("measuredAt",measured.toString())
                .put("powerW",new java.math.BigDecimal("12.345")).putNull("energyIntervalKwh").put("qualityStatus","VALID");
        return e;
    }
    private long inbox(UUID id){return jdbc.queryForObject("select count(*) from event_inbox where event_id=?",Long.class,id);}
    private static void await(BooleanSupplier condition) throws Exception {
        long deadline=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        while(System.nanoTime()<deadline){if(condition.getAsBoolean())return;Thread.sleep(100);}
        assertThat(condition.getAsBoolean()).as("condition within 30 seconds").isTrue();
    }
    private void send(ObjectNode e) throws Exception {kafka.send(MeasurementReadModelService.TOPIC,e.at("/payload/serverId").asText(),e.toString()).get(10,TimeUnit.SECONDS);}

    @Test @Order(1) void realDeliveryIsIdempotentAndDoesNotRegressLatest() throws Exception {
        UUID server=UUID.randomUUID(),id=UUID.randomUUID();
        var latest=event(id,server,Instant.parse("2026-02-02T00:00:00Z"));
        send(latest);send(latest);
        var older=event(UUID.randomUUID(),server,Instant.parse("2026-02-01T00:00:00Z"));send(older);
        await(()->inbox(UUID.fromString(older.path("eventId").asText()))==1);
        assertThat(inbox(id)).isEqualTo(1);
        assertThat(model.latest(server).path("measurementId").asText()).isEqualTo(latest.at("/payload/measurementId").asText());
        assertThat(jdbc.queryForObject("select count(*) from monitoring_server_latest",Long.class)).isEqualTo(1);
        UUID low=UUID.fromString("00000000-0000-0000-0000-000000000001"),high=UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        UUID tieServer=UUID.randomUUID();var highEvent=event(high,tieServer,Instant.parse("2026-01-01T00:00:00Z"));
        send(highEvent);send(event(low,tieServer,Instant.parse("2026-01-01T00:00:00Z")));
        await(()->inbox(low)==1);
        assertThat(model.latest(tieServer).path("measurementId").asText()).isEqualTo(highEvent.at("/payload/measurementId").asText());
    }
    @Test @Order(2) void poisonAndUnsupportedVersionReachRealDltWithoutInboxWrites() throws Exception {
        String poison="{not-json";UUID invalid=UUID.randomUUID();var version=event(invalid,UUID.randomUUID(),Instant.now());version.put("eventVersion",2);
        // Both values narrow to int 1; neither is version 1 and neither may reach the inbox.
        var positiveOverflow=event(UUID.randomUUID(),UUID.randomUUID(),Instant.now());positiveOverflow.put("eventVersion",4294967297L);
        var negativeOverflow=event(UUID.randomUUID(),UUID.randomUUID(),Instant.now());negativeOverflow.put("eventVersion",-4294967295L);
        kafka.send(MeasurementReadModelService.TOPIC,"invalid",poison).get(10,TimeUnit.SECONDS);
        send(version);send(positiveOverflow);send(negativeOverflow);
        try(var consumer=dltConsumer()){
            Set<String> values=new HashSet<>();
            await(()->{consumer.poll(Duration.ofMillis(200)).forEach(r->values.add(r.value()));
                return values.containsAll(List.of(poison,version.toString(),positiveOverflow.toString(),negativeOverflow.toString()));});
        }
        for(var rejected:List.of(version,positiveOverflow,negativeOverflow))
            assertThat(inbox(UUID.fromString(rejected.path("eventId").asText()))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from monitoring_server_latest",Long.class)).isZero();
        var valid=event(UUID.randomUUID(),UUID.randomUUID(),Instant.now());send(valid);
        await(()->inbox(UUID.fromString(valid.path("eventId").asText()))==1);
    }
    @Test @Order(3) void failedDltDoesNotCommitOrSkipPoisonAndRecoversAfterTopicReturns() throws Exception {
        try(var admin=admin()){
            admin.deleteTopics(List.of(MeasurementConsumerConfiguration.DLT)).all().get(10,TimeUnit.SECONDS);
            await(()->{try{return !admin.listTopics().names().get(3,TimeUnit.SECONDS).contains(MeasurementConsumerConfiguration.DLT);}catch(Exception e){throw new RuntimeException(e);}});
            String poison="{dlt-unavailable";
            var record=kafka.send(MeasurementReadModelService.TOPIC,"invalid",poison).get(10,TimeUnit.SECONDS).getRecordMetadata();
            var valid=event(UUID.randomUUID(),UUID.randomUUID(),Instant.now());send(valid);
            Thread.sleep(4500);
            var offsets=admin.listConsumerGroupOffsets("dcp-ecology-measurements-v1").partitionsToOffsetAndMetadata().get(10,TimeUnit.SECONDS);
            var committed=offsets.get(new TopicPartition(MeasurementReadModelService.TOPIC,record.partition()));
            assertThat(committed==null?0:committed.offset()).isLessThanOrEqualTo(record.offset());
            assertThat(inbox(UUID.fromString(valid.path("eventId").asText()))).isZero();
            admin.createTopics(List.of(new NewTopic(MeasurementConsumerConfiguration.DLT,1,(short)1))).all().get(10,TimeUnit.SECONDS);
            await(()->inbox(UUID.fromString(valid.path("eventId").asText()))==1);
            try(var consumer=dltConsumer()){
                await(()->{for(var r:consumer.poll(Duration.ofMillis(200)))if(r.value().equals(poison))return true;return false;});
            }
        }
    }
    @Test @Order(4) void realBrokerPauseDefersOutboxAndConfirmedRecoveryPublishes() throws Exception {
        var payload=json.createObjectNode().put("jobId",UUID.randomUUID().toString()).put("sourceId",UUID.randomUUID().toString())
                .put("foundCount",4).put("createdCount",4).put("updatedCount",0).put("deletedCount",0).put("completedAt",Instant.now().toString());
        new TransactionTemplate(manager).executeWithoutResult(s->outbox.enqueue(EcologyEventOutbox.INVENTORY_TOPIC,UUID.randomUUID(),payload,"publisher-test"));
        UUID id=jdbc.queryForObject("select id from ecology_outbox_events",UUID.class);
        broker.getDockerClient().pauseContainerCmd(broker.getContainerId()).exec();
        try{
            publisher.publishDue();
            assertThat(jdbc.queryForObject("select status from ecology_outbox_events where id=?",String.class,id)).isEqualTo("PENDING");
            assertThat(jdbc.queryForObject("select attempts from ecology_outbox_events where id=?",Integer.class,id)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select published_at from ecology_outbox_events where id=?",java.sql.Timestamp.class,id)).isNull();
        }finally{broker.getDockerClient().unpauseContainerCmd(broker.getContainerId()).exec();}
        jdbc.update("update ecology_outbox_events set next_attempt_at=now() where id=?",id);
        publisher.publishDue();
        assertThat(jdbc.queryForObject("select status from ecology_outbox_events where id=?",String.class,id)).isEqualTo("PUBLISHED");
        try(var consumer=consumer(EcologyEventOutbox.INVENTORY_TOPIC)){
            await(()->{for(var r:consumer.poll(Duration.ofMillis(200)))if(r.value().contains(id.toString()))return true;return false;});
        }
    }
    private static KafkaConsumer<String,String> dltConsumer(){return consumer(MeasurementConsumerConfiguration.DLT);}
    private static KafkaConsumer<String,String> consumer(String topic){
        var properties=new HashMap<String,Object>();properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,broker.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG,"test-"+UUID.randomUUID());properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,"earliest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,false);properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,StringDeserializer.class);
        var consumer=new KafkaConsumer<String,String>(properties);consumer.subscribe(List.of(topic));return consumer;
    }
}
