package com.erp_maya.pricing.repository;

import com.erp_maya.pricing.domain.ProductPrice;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProductPriceRepository extends JpaRepository<ProductPrice, Long> {

    /** Los que le pueden tocar a un cliente: los de volumen y los de su lista. */
    @Query("SELECT x FROM ProductPrice x WHERE x.companyId = :companyId AND x.productId IN (:productIds) "
            + "AND (x.priceListId IS NULL OR x.priceListId = :listId)")
    List<ProductPrice> queTocan(Long companyId, Collection<Long> productIds, @Nullable Long listId);

    /** Los de volumen. */
    List<ProductPrice> findByCompanyIdAndProductIdInAndPriceListIdIsNullOrderByMinQuantity(Long companyId, Collection<Long> productIds);

    /** Los propios de una lista, por nombre de producto. `patron` ya viene como «%texto%» en minúsculas. */
    @Query(value = "SELECT x FROM ProductPrice x, Product p WHERE p.id = x.productId AND x.companyId = :companyId "
            + "AND x.priceListId = :listId AND (LOWER(p.name) LIKE :patron OR LOWER(p.sku) LIKE :patron) ORDER BY LOWER(p.name), x.id",
           countQuery = "SELECT COUNT(x) FROM ProductPrice x, Product p WHERE p.id = x.productId AND x.companyId = :companyId "
            + "AND x.priceListId = :listId AND (LOWER(p.name) LIKE :patron OR LOWER(p.sku) LIKE :patron)")
    Page<ProductPrice> propios(Long companyId, Long listId, String patron, Pageable pageable);

    List<ProductPrice> findByCompanyIdAndPriceListIdAndProductId(Long companyId, Long priceListId, Long productId);

    Optional<ProductPrice> findByIdAndCompanyIdAndPriceListId(Long id, Long companyId, Long priceListId);
}
