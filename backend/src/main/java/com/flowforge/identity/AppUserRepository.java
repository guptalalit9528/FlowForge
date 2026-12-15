package com.flowforge.identity;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.email = :email")
    Optional<AppUser> lockByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AppUser u where u.id = :id")
    Optional<AppUser> lockById(UUID id);

    @Query(value = """
        SELECT u.* FROM flowforge.app_user u
        LEFT JOIN flowforge.department d ON d.id=coalesce(u.department_id,u.requested_department_id)
        WHERE (strpos(lower(display_name), :q)>0 OR strpos(email, :q)>0 OR strpos(lower(d.department_code),:q)>0)
        AND (CAST(:departmentId AS uuid) IS NULL OR d.id=:departmentId)
        AND (:role='' OR EXISTS (SELECT 1 FROM flowforge.user_role ur JOIN flowforge.app_role ar ON ar.id=ur.role_id
             WHERE ur.user_id=u.id AND ar.code=:role))
        AND (:verification='' OR (CASE WHEN u.verified_at IS NULL THEN 'UNVERIFIED' ELSE 'VERIFIED' END)=:verification)
        AND (:membership='' OR (CASE WHEN u.department_id IS NOT NULL THEN 'APPROVED'
             WHEN u.requested_department_id IS NOT NULL AND u.registration_state IN ('PENDING','VERIFY') THEN 'REQUESTED'
             ELSE 'UNASSIGNED' END)=:membership)
        AND (:status='' OR CASE WHEN enabled THEN 'ACTIVE' WHEN registration_state='APPROVED'
          THEN 'DISABLED' ELSE registration_state END = :status)
        ORDER BY email
        """, nativeQuery=true)
    org.springframework.data.domain.Page<AppUser> search(String q, String status, UUID departmentId, String role, String verification, String membership, org.springframework.data.domain.Pageable paging);

    boolean existsByRoles_Code(RoleCode code);
}
