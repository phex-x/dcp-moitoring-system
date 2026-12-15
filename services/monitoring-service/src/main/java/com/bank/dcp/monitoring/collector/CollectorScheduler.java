package com.bank.dcp.monitoring.collector;

import com.bank.dcp.monitoring.source.repository.MeasurementSourceRepository;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@Slf4j
@ConditionalOnProperty(name="monitoring.collector.scheduling.enabled", havingValue="true")
public class CollectorScheduler {
    private final MeasurementSourceRepository sources;
    private final CollectorSyncService sync;
    private final int batchSize;
    public CollectorScheduler(MeasurementSourceRepository sources, CollectorSyncService sync,
            @Value("${monitoring.collector.scheduling.batch-size:100}") int batchSize,
            @Value("${monitoring.collector.scheduling.fixed-delay-ms:1000}") long delay) {
        if (batchSize < 1 || batchSize > 1000 || delay < 1) throw new IllegalArgumentException("Invalid collector scheduling settings");
        this.sources=sources; this.sync=sync; this.batchSize=batchSize;
    }
    @Scheduled(fixedDelayString="${monitoring.collector.scheduling.fixed-delay-ms:1000}")
    public void tick() {
        for (var id : sources.findDue(Instant.now(), batchSize)) {
            try { sync.synchronize(id, null, true); }
            catch (RuntimeException exception) { log.error("Scheduled collection failed for source {}", id, exception); }
        }
    }
}
