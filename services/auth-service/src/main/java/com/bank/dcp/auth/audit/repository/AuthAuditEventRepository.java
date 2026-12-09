package com.bank.dcp.auth.audit.repository;

import com.bank.dcp.auth.audit.entity.AuthAuditEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface AuthAuditEventRepository extends JpaRepository<AuthAuditEventEntity, UUID>,
        JpaSpecificationExecutor<AuthAuditEventEntity> {
}
