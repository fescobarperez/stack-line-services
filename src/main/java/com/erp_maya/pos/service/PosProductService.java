package com.erp_maya.pos.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.repository.ProductBarcodeRepository;
import com.erp_maya.catalog.service.ProductSaleUnits;
import com.erp_maya.catalog.service.ProductSearch;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.repository.ProductStockRepository;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.pos.dto.PosProductDtos;
import com.erp_maya.pricing.service.PriceService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lo que la caja busca y muestra. Trae una página, no el catálogo: con 15,000
 * productos, abrir la caja descargaba varios megas y se repetía en cada venta.
 */
@Singleton
public class PosProductService {

    static final int MAX_SIZE = 100;

    private final ProductSearch search;
    private final ProductService products;
    private final ProductStockRepository stock;
    private final ProductSaleUnits saleUnits;
    private final ProductBarcodeRepository barcodes;
    private final ClientRepository clients;
    private final PriceService prices;
    private final TenantContext tenant;

    public PosProductService(ProductSearch search, ProductService products, ProductStockRepository stock,
                             ProductSaleUnits saleUnits, ProductBarcodeRepository barcodes, ClientRepository clients,
                             PriceService prices, TenantContext tenant) {
        this.clients = clients;
        this.prices = prices;
        this.saleUnits = saleUnits;
        this.barcodes = barcodes;
        this.search = search;
        this.products = products;
        this.stock = stock;
        this.tenant = tenant;
    }

    /**
     * @param q      código, SKU, nombre, marca, categoría… vacío = lo más vendido primero
     * @param clientId a quién se le vende: sus precios vienen en {@code tiers}
     * @param ids    en vez de buscar, justo esos: la caja repone la existencia de lo que acaba de vender, y los precios
     *               del carrito al cambiar de cliente
     */
    @Transactional
    public Page<PosProductDtos.Product> list(@Nullable String q, @Nullable Long categoryId, @Nullable Long branchId,
                                             @Nullable Long clientId, @Nullable List<Long> ids, int page, int size) {
        int cuantos = Math.clamp(size, 1, MAX_SIZE);
        int cual = Math.max(0, page);
        Pageable pageable = Pageable.from(cual, cuantos);
        if (ids != null && !ids.isEmpty()) {
            List<Long> pedidos = ids.stream().distinct().limit(MAX_SIZE).toList();
            return Page.of(conExistencia(pedidos, Set.of(), "", branchId, clientId), pageable, (long) pedidos.size());
        }
        ProductSearch.Found f = search.find(new ProductSearch.Filter(q, "sellable",
                categoryId == null ? null : products.categoriaYSubcategorias(categoryId), true, branchId, null), cual, cuantos);
        return Page.of(conExistencia(f.ids(), f.exact(), q == null ? "" : q.strip(), branchId, clientId), pageable, f.total());
    }

    private List<PosProductDtos.Product> conExistencia(List<Long> ids, Set<Long> exactos, String buscado, @Nullable Long branchId,
                                                       @Nullable Long clientId) {
        if (ids.isEmpty()) return List.of();
        Map<Long, BigDecimal> aqui = new HashMap<>();
        Map<Long, BigDecimal> enOtras = new HashMap<>();
        LocalDate hoy = LocalDate.now(StockService.GUATEMALA);
        for (Object[] r : stock.vendiblesPorSucursal(tenant.getCompanyId(), ids, hoy)) {
            boolean propia = branchId == null || branchId.equals(r[1]);
            (propia ? aqui : enOtras).merge((Long) r[0], (BigDecimal) r[2], BigDecimal::add);
        }
        Map<Long, List<ProductSaleUnit>> unidades = saleUnits.of(ids);
        Map<Long, Long> escaneada = new HashMap<>();
        if (!exactos.isEmpty()) {
            barcodes.findByCompanyIdAndCodeIgnoreCase(tenant.getCompanyId(), buscado)
                    .forEach(b -> escaneada.put(b.getProductId(), b.getSaleUnitId() == null ? 0L : b.getSaleUnitId()));
        }
        PriceService.Precios precios = prices.de(ids, prices.listaDe(clientId == null ? null
                : clients.findByIdAndCompanyId(clientId, tenant.getCompanyId()).orElse(null)));
        return products.inOrder(ids).stream().map(p -> toResponse(p,
                aqui.getOrDefault(p.getId(), BigDecimal.ZERO), enOtras.getOrDefault(p.getId(), BigDecimal.ZERO),
                exactos.contains(p.getId()), escaneada.get(p.getId()), unidades.getOrDefault(p.getId(), List.of()), precios)).toList();
    }

    private static PosProductDtos.Product toResponse(Product p, BigDecimal aqui, BigDecimal enOtras, boolean exacto,
                                                     @Nullable Long escaneada, List<ProductSaleUnit> unidades,
                                                     PriceService.Precios precios) {
        Category c = p.getCategory();
        return new PosProductDtos.Product(p.getId(), p.getSku(), p.getName(), p.getBrand(),
                c == null ? null : c.getId(), c == null ? null : c.getName(), p.getPrice(), p.getUnit(), p.getSellStep(),
                StockService.tracksStock(p), p.usesLots(), p.getMinStock(),
                p.getImageUpdatedAt() == null ? null : p.getImageUpdatedAt().toEpochMilli(), aqui, enOtras, exacto, escaneada,
                unidades.stream().filter(ProductSaleUnit::isActive).map(u -> new PosProductDtos.SaleUnit(u.getId(), u.getName(),
                        u.getFactor(), ProductSaleUnits.price(p, u), u.getSellStep(), u.isPreferred(), tiers(precios, p, u))).toList(),
                tiers(precios, p, null));
    }

    private static List<PosProductDtos.Tier> tiers(PriceService.Precios precios, Product p, @Nullable ProductSaleUnit u) {
        return precios.tiers(p, u).stream().map(t -> new PosProductDtos.Tier(t.min(), t.price(), t.source())).toList();
    }
}
