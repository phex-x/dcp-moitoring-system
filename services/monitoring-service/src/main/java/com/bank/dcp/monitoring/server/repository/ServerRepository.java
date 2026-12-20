package com.bank.dcp.monitoring.server.repository;

import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import com.bank.dcp.monitoring.server.entity.Server;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import java.util.UUID;
import java.util.Optional;
import java.util.List;

public interface ServerRepository extends JpaRepository<Server, UUID> {
    Optional<Server> getServerById(UUID id);

    @Query("select server from Server server where server.rack.dataCenter.id = :dataCenterId and server.status = :status")
    List<Server> getAllByDataCenterIdAndStatus(@Param("dataCenterId") UUID dataCenterId, @Param("status") InfrastructureStatus status);

    @Query("""
            select server.status as status, count(server.id) as serverCount
            from Server server
            where server.rack.dataCenter.id = :dataCenterId
            group by server.status
            """)
    List<ServerStatusCountProjection> getStatusCountsByDataCenterId(@Param("dataCenterId") UUID dataCenterId);

    interface ServerStatusCountProjection {
        InfrastructureStatus getStatus();

        long getServerCount();
    }


    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from Server e where e.id = :id")
    java.util.Optional<Server> findForUpdate(@org.springframework.data.repository.query.Param("id") java.util.UUID id);
}
