package com.erp_maya.authorization.repository;

import com.erp_maya.authorization.domain.*;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Repositorios del motor de autorizaciones, agrupados por ser todos triviales. */
public class AuthorizationRepositories {

    @Repository
    public interface Levels extends JpaRepository<AuthorizationLevel, Long> {
        List<AuthorizationLevel> findByCompanyIdOrderByRankAsc(Long companyId);
        Optional<AuthorizationLevel> findByIdAndCompanyId(Long id, Long companyId);
        Optional<AuthorizationLevel> findByCompanyIdAndCode(Long companyId, String code);
    }

    @Repository
    public interface Types extends JpaRepository<AuthorizationType, Long> {
        List<AuthorizationType> findByCompanyIdOrderByNameAsc(Long companyId);
        Optional<AuthorizationType> findByCompanyIdAndCode(Long companyId, String code);
        Optional<AuthorizationType> findByIdAndCompanyId(Long id, Long companyId);
    }

    @Repository
    public interface Rules extends JpaRepository<AuthorizationRule, Long> {
        List<AuthorizationRule> findByCompanyIdAndTypeIdAndActiveTrue(Long companyId, Long typeId);
        Optional<AuthorizationRule> findByIdAndCompanyId(Long id, Long companyId);
        List<AuthorizationRule> findByCompanyId(Long companyId);
    }

    @Repository
    public interface Requests extends JpaRepository<AuthorizationRequest, Long> {
        Optional<AuthorizationRequest> findByIdAndCompanyId(Long id, Long companyId);
        List<AuthorizationRequest> findByCompanyIdAndStatusOrderByIdDesc(Long companyId, String status);
        List<AuthorizationRequest> findByCompanyIdAndRequestedByOrderByIdDesc(Long companyId, Long requestedBy);

        /** Lo que pidió esa persona y se decidió hace poco, para avisarle. */
        List<AuthorizationRequest> findByCompanyIdAndRequestedByAndResolvedAtAfterOrderByResolvedAtDesc(
                Long companyId, Long requestedBy, java.time.Instant desde);

        /** Historial: lo último que se resolvió, primero. */
        Page<AuthorizationRequest> findByCompanyIdAndStatusOrderByResolvedAtDescAndIdDesc(
                Long companyId, String status, Pageable pageable);

        Page<AuthorizationRequest> findByCompanyIdAndStatusAndRequestedByOrderByResolvedAtDescAndIdDesc(
                Long companyId, String status, Long requestedBy, Pageable pageable);

        /** La gasta si nadie la ha gastado. Devuelve 0 si ya estaba usada. */
        @Query("UPDATE AuthorizationRequest r SET r.usedAt = :cuando, r.usedFor = :documento "
                + "WHERE r.id = :id AND r.companyId = :companyId AND r.usedAt IS NULL")
        int updateUsada(Long id, Long companyId, java.time.Instant cuando, String documento);
    }

    @Repository
    public interface Steps extends JpaRepository<AuthorizationStep, Long> {
        List<AuthorizationStep> findByRequestIdInOrderByIdAsc(Collection<Long> requestIds);
    }

    @Repository
    public interface UserBranches extends JpaRepository<UserBranch, Long> {
        List<UserBranch> findByCompanyIdAndUserId(Long companyId, Long userId);
        boolean existsByUserIdAndBranchId(Long userId, Long branchId);

        /** Aprobadores con alcance sobre la sucursal y rango suficiente. */
        @Query("""
            SELECT ub.userId FROM UserBranch ub
            WHERE ub.companyId = :companyId AND ub.branchId = :branchId
            """)
        List<Long> approverIdsForBranch(Long companyId, Long branchId);
    }
}
