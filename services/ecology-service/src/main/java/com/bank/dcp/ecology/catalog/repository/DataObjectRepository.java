package com.bank.dcp.ecology.catalog.repository;

import com.bank.dcp.ecology.catalog.entity.DataObject;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DataObjectRepository extends JpaRepository<DataObject, UUID>, JpaSpecificationExecutor<DataObject> {
    boolean existsBySourceIdAndExternalObjectId(UUID sourceId, String externalObjectId);

    @Query("select o.sourceId from DataObject o where o.id = :id")
    Optional<UUID> findSourceIdById(@Param("id") UUID id);
}
