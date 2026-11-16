package com.smartcommerce.identity.access;

import com.smartcommerce.identity.common.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

    List<Membership> findByUserIdAndStatus(UUID userId, ActiveStatus status);

    List<Membership> findByCompanyId(UUID companyId);

    /** Búsqueda acotada a la empresa: una membresía ajena no se alcanza ni conociendo su id. */
    Optional<Membership> findByIdAndCompanyId(UUID id, UUID companyId);

    long countByCompanyIdAndRoleIdAndStatus(UUID companyId, UUID roleId, ActiveStatus status);
}