package com.bank.dcp.monitoring.datacenter.repository;

import com.bank.dcp.monitoring.datacenter.entity.DataCenter;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;

public interface DataCenterRepository extends JpaRepository<DataCenter, UUID> {
    Optional<DataCenter> getDataCenterById(UUID id);


    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from DataCenter e where e.id = :id")
    java.util.Optional<DataCenter> findForUpdate(@org.springframework.data.repository.query.Param("id") java.util.UUID id);
}
