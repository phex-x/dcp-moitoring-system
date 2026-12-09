package com.bank.dcp.auth.role.repository;

import com.bank.dcp.auth.role.entity.UserRoleEntity;
import com.bank.dcp.auth.role.entity.UserRoleId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface UserRoleRepository extends JpaRepository<UserRoleEntity, UserRoleId> {
    List<UserRoleEntity> findAllByUser_Id(UUID userId);

    void deleteAllByUser_Id(UUID userId);

    boolean existsByRole_Code(String roleCode);
}
