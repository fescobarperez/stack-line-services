package com.erp_maya.pricing.repository;

import com.erp_maya.pricing.domain.PriceList;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PriceListRepository extends JpaRepository<PriceList, Long> {

    List<PriceList> findByCompanyIdOrderByName(Long companyId);

    Optional<PriceList> findByIdAndCompanyId(Long id, Long companyId);

    /** Cuántos clientes tiene cada lista: [lista, clientes]. La que no tiene no sale. */
    @Query("SELECT c.priceListId, COUNT(c) FROM Client c WHERE c.companyId = :companyId AND c.priceListId IS NOT NULL GROUP BY c.priceListId")
    List<Object[]> clientes(Long companyId);

    /** Cuántos precios propios tiene cada lista: [lista, precios]. */
    @Query("SELECT x.priceListId, COUNT(x) FROM ProductPrice x WHERE x.companyId = :companyId AND x.priceListId IS NOT NULL GROUP BY x.priceListId")
    List<Object[]> preciosPropios(Long companyId);
}
