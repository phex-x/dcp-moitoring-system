package com.bank.dcp.ecology.events;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Broker ack precedes PUBLISHED; a failed DB commit may intentionally cause a duplicate delivery. */
@Component
@ConditionalOnProperty(name="dcp.events.enabled",havingValue="true")
public class EventOutboxPublisher {
    private static final Logger log=LoggerFactory.getLogger(EventOutboxPublisher.class);
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String,String> kafka;
    private final TransactionTemplate transaction;
    private final int batchSize,maxAttempts,sendTimeout;
    public EventOutboxPublisher(JdbcTemplate jdbc,@Qualifier("eventsKafkaTemplate") KafkaTemplate<String,String> kafka,
            PlatformTransactionManager manager,@Value("${dcp.events.batch-size:50}") int batchSize,
            @Value("${dcp.events.max-attempts:10}") int maxAttempts,@Value("${dcp.events.send-timeout-ms:5000}") int sendTimeout,
            @Value("${dcp.events.publish-delay-ms:1000}") long publishDelay) {
        if(batchSize<1||batchSize>100||maxAttempts<1||maxAttempts>100||sendTimeout<100||sendTimeout>30000||publishDelay<1)
            throw new IllegalArgumentException("Invalid event publisher settings");
        this.jdbc=jdbc;this.kafka=kafka;this.batchSize=batchSize;this.maxAttempts=maxAttempts;this.sendTimeout=sendTimeout;
        this.transaction=new TransactionTemplate(manager);
    }
    @Scheduled(fixedDelayString="${dcp.events.publish-delay-ms:1000}")
    public void publishDue() {
        transaction.executeWithoutResult(status->{
            var rows=jdbc.query("select id,aggregate_id,event_type,payload::text,attempts from ecology_outbox_events where status='PENDING' and next_attempt_at<=? order by created_at,id limit ? for update skip locked",
                    (rs,row)->new Pending(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),rs.getInt(5)),Timestamp.from(Instant.now()),batchSize);
            for(Pending event:rows) {
                try {
                    kafka.send(event.type,event.aggregateId.toString(),event.payload).get(sendTimeout,TimeUnit.MILLISECONDS);
                    jdbc.update("update ecology_outbox_events set status='PUBLISHED',published_at=?,attempts=attempts+1,last_error=null where id=?",Timestamp.from(Instant.now()),event.id);
                } catch(Exception failure) {
                    if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
                    int attempts=event.attempts+1;
                    long delay=Math.min(300L,1L<<Math.min(attempts,9));
                    jdbc.update("update ecology_outbox_events set status=?,attempts=?,next_attempt_at=?,last_error=? where id=?",
                            attempts>=maxAttempts?"FAILED":"PENDING",attempts,Timestamp.from(Instant.now().plusSeconds(delay)),"Broker acknowledgement unavailable",event.id);
                    log.warn("Event {} publication deferred (attempt {})",event.id,attempts);
                    if(Thread.currentThread().isInterrupted())break;
                }
            }
        });
    }
    private record Pending(UUID id,UUID aggregateId,String type,String payload,int attempts){}
}
