package com.bank.dcp.ecology.catalog;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import com.bank.dcp.ecology.catalog.dto.DataObjectCreateRequest;
import com.bank.dcp.ecology.catalog.dto.DataObjectPatchRequest;
import com.bank.dcp.ecology.catalog.dto.DataObjectResponse;
import com.bank.dcp.ecology.catalog.service.DataObjectService;
import com.bank.dcp.ecology.common.enums.DataSourceStatus;
import com.bank.dcp.ecology.common.enums.DataSourceType;
import com.bank.dcp.ecology.common.exception.BusinessRuleViolationException;
import com.bank.dcp.ecology.common.exception.ResourceConflictException;
import com.bank.dcp.ecology.source.dto.DataSourceCreateRequest;
import com.bank.dcp.ecology.source.repository.DataSourceRepository;
import com.bank.dcp.ecology.source.service.DataSourceService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class CatalogConcurrencyIntegrationTest extends AbstractEcologyIntegrationTest {
    @Autowired DataSourceService sourceService;
    @Autowired DataObjectService objectService;
    @Autowired DataSourceRepository sources;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    private final List<UUID> ownedSources = new ArrayList<>();

    @AfterEach
    void cleanOwnCatalog() {
        for (UUID id : ownedSources) {
            jdbc.update("update data_objects set parent_object_id = null where source_id = ?", id);
            jdbc.update("delete from data_objects where source_id = ?", id);
            jdbc.update("delete from data_sources where id = ?", id);
        }
    }

    @Test
    void concurrentDuplicateCreateCommitsOneIdentityOnly() throws Exception {
        UUID sourceId = source();
        var request = createRequest(sourceId, "same-external-id");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<DataObjectResponse>> attempts = List.of(
                    pool.submit(() -> { awaitLatch(start); return objectService.create(request); }),
                    pool.submit(() -> { awaitLatch(start); return objectService.create(request); }));
            start.countDown();
            int successful = 0;
            int conflicting = 0;
            for (var attempt : attempts) {
                try {
                    attempt.get(10, TimeUnit.SECONDS);
                    successful++;
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOf(ResourceConflictException.class);
                    conflicting++;
                }
            }
            assertThat(successful).isEqualTo(1);
            assertThat(conflicting).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select count(*) from data_objects where source_id = ?", Long.class, sourceId))
                .isEqualTo(1L);
    }

    @Test
    void sourceDeactivationSerializesWithCreateAndPreventsWriteAfterCommit() throws Exception {
        UUID sourceId = source();
        var started = new CountDownLatch(1);
        var pending = new AtomicReference<Future<DataObjectResponse>>();
        try (var pool = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var source = sources.findByIdForUpdate(sourceId).orElseThrow();
                source.setStatus(DataSourceStatus.INACTIVE);
                pending.set(pool.submit(() -> {
                    started.countDown();
                    return objectService.create(createRequest(sourceId, "after-deactivation"));
                }));
                awaitLatch(started);
                await().during(Duration.ofMillis(200)).atMost(Duration.ofSeconds(2))
                        .until(() -> !pending.get().isDone());
            });
            assertThatThrownBy(() -> pending.get().get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(BusinessRuleViolationException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from data_objects where source_id = ?", Long.class, sourceId))
                .isZero();
    }

    @Test
    void blockedConcurrentPatchesReadFreshObjectAndPreserveBothFieldChanges() throws Exception {
        UUID sourceId = source();
        UUID objectId = objectService.create(createRequest(sourceId, "patched-object")).id();
        var started = new CountDownLatch(2);
        var namePatch = new AtomicReference<Future<DataObjectResponse>>();
        var categoryPatch = new AtomicReference<Future<DataObjectResponse>>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                sources.findByIdForUpdate(sourceId).orElseThrow();
                namePatch.set(pool.submit(() -> {
                    started.countDown();
                    return objectService.patch(objectId, patchRequest("New name", null));
                }));
                categoryPatch.set(pool.submit(() -> {
                    started.countDown();
                    return objectService.patch(objectId, patchRequest(null, "New category"));
                }));
                awaitLatch(started);
                await().during(Duration.ofMillis(200)).atMost(Duration.ofSeconds(2))
                        .until(() -> !namePatch.get().isDone() && !categoryPatch.get().isDone());
            });
            namePatch.get().get(10, TimeUnit.SECONDS);
            categoryPatch.get().get(10, TimeUnit.SECONDS);
        }
        var result = objectService.getById(objectId, false);
        assertThat(result.name()).isEqualTo("New name");
        assertThat(result.category()).isEqualTo("New category");
    }

    private UUID source() {
        UUID id = sourceService.create(new DataSourceCreateRequest("concurrency-" + UUID.randomUUID(),
                DataSourceType.DATABASE, null, null, null)).id();
        ownedSources.add(id);
        return id;
    }

    private static DataObjectCreateRequest createRequest(UUID sourceId, String externalId) {
        return new DataObjectCreateRequest(sourceId, externalId, "Report", "CSV",
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static DataObjectPatchRequest patchRequest(String name, String category) {
        return new DataObjectPatchRequest(name, null, category, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Ожидание конкурентной операции прервано", exception);
        }
    }
}
