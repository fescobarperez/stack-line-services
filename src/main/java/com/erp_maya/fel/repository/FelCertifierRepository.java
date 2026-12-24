package com.erp_maya.fel.repository;

import com.erp_maya.fel.domain.FelCertifier;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Optional;

@Repository
public interface FelCertifierRepository extends JpaRepository<FelCertifier, Long> {

    Optional<FelCertifier> findByCode(String code);
}
