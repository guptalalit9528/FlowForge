package com.flowforge.identity;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface AppRoleRepository extends JpaRepository<AppRole, UUID> {

    Set<AppRole> findByCodeIn(Collection<RoleCode> codes);
}
