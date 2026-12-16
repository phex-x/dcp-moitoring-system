package com.bank.dcp.ecology.persistence;

import com.bank.dcp.ecology.catalog.entity.DataObject;
import com.bank.dcp.ecology.catalog.repository.DataObjectRepository;
import com.bank.dcp.ecology.common.enums.DataObjectStatus;
import com.bank.dcp.ecology.common.enums.DataSourceType;
import com.bank.dcp.ecology.source.entity.DataSource;
import com.bank.dcp.ecology.source.repository.DataSourceRepository;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class CatalogJpaMappingTest {
    @Container static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test
    void validatesProductionSchemaAndRoundTripsMetadataWithScalarRelationsAndTimestamps() throws Exception {
        try (var migrations = new Liquibase("db/changelog/db.changelog-master.yaml", new ClassLoaderResourceAccessor(),
                new JdbcConnection(DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())))) {
            migrations.update(new Contexts(), new LabelExpression());
        }
        var configuration = new Configuration().addAnnotatedClass(DataSource.class).addAnnotatedClass(DataObject.class)
                .setProperty("hibernate.connection.url", DATABASE.getJdbcUrl())
                .setProperty("hibernate.connection.username", DATABASE.getUsername())
                .setProperty("hibernate.connection.password", DATABASE.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jdbc.time_zone", "UTC");
        try (var factory = configuration.buildSessionFactory(); var entityManager = factory.createEntityManager()) {
            var repositories = new JpaRepositoryFactory(entityManager);
            var sources = repositories.getRepository(DataSourceRepository.class);
            var objects = repositories.getRepository(DataObjectRepository.class);
            entityManager.getTransaction().begin();
            var source = new DataSource();
            source.setName("Каталог");
            source.setType(DataSourceType.OBJECT_STORAGE);
            source = sources.saveAndFlush(source);
            assertThat(source.getId()).isNotNull();
            assertThat(source.getCreatedAt()).isNotNull().isEqualTo(source.getUpdatedAt());
            var object = new DataObject();
            object.setSourceId(source.getId());
            object.setExternalObjectId("bucket/report.csv");
            object.setName("Отчёт");
            object.setDataType("CSV");
            object.setDerived(true);
            object.setMetadata(Map.of("origin", "manual", "nested", Map.of("tags", List.of("a", "b"))));
            object = objects.saveAndFlush(object);
            var id = object.getId();
            var sourceId = source.getId();
            assertThat(object.getDiscoveredAt()).isNotNull().isEqualTo(object.getUpdatedAt());
            entityManager.getTransaction().commit();
            entityManager.clear();

            entityManager.getTransaction().begin();
            assertThat(objects.findSourceIdById(id)).contains(sourceId);
            assertThat(sources.findByIdForUpdate(sourceId)).isPresent();
            assertThat(objects.existsBySourceIdAndExternalObjectId(sourceId, "bucket/report.csv")).isTrue();
            var stored = objects.findById(id).orElseThrow();
            assertThat(stored.getMetadata()).isEqualTo(object.getMetadata());
            assertThat(stored.isDerived()).isTrue();
            assertThat(stored.getSizeBytes()).isNull();
            assertThat(stored.getRecordCount()).isNull();
            assertThat(stored.getVersionNo()).isNull();
            var discoveredAt = stored.getDiscoveredAt();
            stored.setStatus(DataObjectStatus.INACTIVE);
            objects.flush();
            entityManager.getTransaction().commit();
            entityManager.clear();
            var inactive = objects.findById(id).orElseThrow();
            assertThat(inactive.getDiscoveredAt()).isEqualTo(discoveredAt);
            assertThat(inactive.getUpdatedAt()).isAfterOrEqualTo(inactive.getDiscoveredAt());
            assertThat(objects.existsBySourceIdAndExternalObjectId(sourceId, "bucket/report.csv")).isTrue();
        }
    }
}
