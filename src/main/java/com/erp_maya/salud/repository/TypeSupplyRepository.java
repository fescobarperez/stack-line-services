package com.erp_maya.salud.repository;

import com.erp_maya.salud.domain.TypeSupply;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;

@Repository
public interface TypeSupplyRepository extends JpaRepository<TypeSupply, Long> {

    List<TypeSupply> findByTypeIdAndCompanyIdOrderByPosition(Long typeId, Long companyId);

    List<TypeSupply> findByCompanyId(Long companyId);
}
