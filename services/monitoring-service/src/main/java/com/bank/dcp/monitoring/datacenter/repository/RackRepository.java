package com.bank.dcp.monitoring.datacenter.repository;

import com.bank.dcp.monitoring.datacenter.entity.Rack;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;

public interface RackRepository extends JpaRepository<Rack, UUID> {
    Optional<Rack> getRackById(UUID id);


    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from Rack e where e.id = :id")
    java.util.Optional<Rack> findForUpdate(@org.springframework.data.repository.query.Param("id") java.util.UUID id);
}
