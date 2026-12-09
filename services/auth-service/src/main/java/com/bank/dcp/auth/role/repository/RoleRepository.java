package com.bank.dcp.auth.role.repository;

import com.bank.dcp.auth.role.entity.RoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoleRepository extends JpaRepository<RoleEntity, UUID> {
    Optional<RoleEntity> findByCode(String code);

    List<RoleEntity> findAllByCodeIn(Collection<String> codes);
}
