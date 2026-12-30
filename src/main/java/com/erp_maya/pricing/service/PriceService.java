package com.erp_maya.pricing.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pricing.domain.PriceList;
import com.erp_maya.pricing.domain.ProductPrice;
import com.erp_maya.pricing.repository.PriceListRepository;
import com.erp_maya.pricing.repository.ProductPriceRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * El precio que se le cobra a un cliente. Lo usan la caja, Cotizaciones y TINO: el
 * mostrador y la cotización dan lo mismo porque nadie más hace esta cuenta.
 */
@Singleton
public class PriceService {

    /** Las listas van en el plan junto a las promociones; el precio por volumen es de todos los planes. */
    private static final String MODULO = "commercial";

    private final PriceListRepository lists;
    private final ProductPriceRepository prices;
    private final SubscriptionService subscriptions;
    private final TenantContext tenant;

    public PriceService(PriceListRepository lists, ProductPriceRepository prices, SubscriptionService subscriptions,
                        TenantContext tenant) {
        this.lists = lists;
        this.prices = prices;
        this.subscriptions = subscriptions;
        this.tenant = tenant;
    }

    /** ¿Hoy se cobra con esa lista? No si está desactivada o si el plan ya no las incluye. */
    @Transactional
    public boolean aplica(PriceList lista) {
        return lista.isActive() && subscriptions.modules(lista.getCompanyId()).contains(MODULO);
    }

    /** La lista con que se le vende; nula si paga el precio público. */
    @Transactional
    public @Nullable PriceList listaDe(@Nullable Client cliente) {
        if (cliente == null || cliente.getPriceListId() == null) return null;
        return lists.findByIdAndCompanyId(cliente.getPriceListId(), tenant.getCompanyId()).filter(this::aplica).orElse(null);
    }

    /** Los precios de esos productos para quien compra con esa lista. */
    @Transactional
    public Precios de(Collection<Long> productIds, @Nullable PriceList lista) {
        if (productIds.isEmpty()) return new Precios(lista, Map.of());
        return new Precios(lista, prices.queTocan(tenant.getCompanyId(), productIds, lista == null ? null : lista.getId())
                .stream().collect(Collectors.groupingBy(ProductPrice::getProductId)));
    }

    /** Lo ya leído de la base: se puede preguntar por cada renglón sin otra consulta. */
    public record Precios(@Nullable PriceList lista, Map<Long, List<ProductPrice>> porProducto) {

        public List<PriceRules.Tier> tiers(Product p, @Nullable ProductSaleUnit u) {
            return PriceRules.tiers(p, u, lista, porProducto.getOrDefault(p.getId(), List.of()));
        }

        /** El precio por llevar esa cantidad en esa unidad. */
        public BigDecimal precio(Product p, @Nullable ProductSaleUnit u, BigDecimal cantidad) {
            return PriceRules.price(PriceRules.publico(p, u), tiers(p, u), cantidad);
        }
    }
}
