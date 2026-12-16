package com.bank.dcp.ecology.source.repository;

import com.bank.dcp.ecology.source.entity.DataSource;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DataSourceRepository extends JpaRepository<DataSource, UUID>, JpaSpecificationExecutor<DataSource> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DataSource s where s.id = :id")
    Optional<DataSource> findByIdForUpdate(@Param("id") UUID id);
}
