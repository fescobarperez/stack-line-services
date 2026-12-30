package com.erp_maya.pricing.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.catalog.service.ProductSaleUnits;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.pricing.domain.PriceList;
import com.erp_maya.pricing.domain.ProductPrice;
import com.erp_maya.pricing.dto.PriceListDtos;
import com.erp_maya.pricing.repository.PriceListRepository;
import com.erp_maya.pricing.repository.ProductPriceRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Las listas de precios y los precios propios de cada una. Lo que se cobra lo decide {@link PriceService}. */
@Singleton
public class PriceListService {

    static final int MAX_SIZE = 100;
    private static final BigDecimal CIEN = BigDecimal.valueOf(100);

    private final PriceListRepository lists;
    private final ProductPriceRepository prices;
    private final ProductRepository products;
    private final ProductSaleUnits saleUnits;
    private final TenantContext tenant;

    public PriceListService(PriceListRepository lists, ProductPriceRepository prices, ProductRepository products,
                            ProductSaleUnits saleUnits, TenantContext tenant) {
        this.lists = lists;
        this.prices = prices;
        this.products = products;
        this.saleUnits = saleUnits;
        this.tenant = tenant;
    }

    @Transactional
    public List<PriceListDtos.Response> list() {
        Long companyId = tenant.getCompanyId();
        Map<Long, Long> clientes = conteo(lists.clientes(companyId));
        Map<Long, Long> propios = conteo(lists.preciosPropios(companyId));
        return lists.findByCompanyIdOrderByName(companyId).stream()
                .map(l -> toResponse(l, clientes.getOrDefault(l.getId(), 0L), propios.getOrDefault(l.getId(), 0L))).toList();
    }

    @Transactional
    public PriceListDtos.Response create(PriceListDtos.Request req) {
        PriceList l = new PriceList();
        l.setCompanyId(tenant.getCompanyId());
        aplicar(l, req);
        return toResponse(lists.save(l), 0, 0);
    }

    @Transactional
    public PriceListDtos.Response update(Long id, PriceListDtos.Request req) {
        PriceList l = find(id);
        aplicar(l, req);
        lists.update(l);
        return toResponse(l, clientes(id), conteo(lists.preciosPropios(l.getCompanyId())).getOrDefault(id, 0L));
    }

    /** Con clientes no se borra: pasarían al precio público sin que nadie lo decidiera. */
    @Transactional
    public void delete(Long id) {
        PriceList l = find(id);
        long clientes = clientes(id);
        if (clientes > 0) {
            boolean uno = clientes == 1;
            throw new IllegalStateException((uno ? "Un cliente usa" : clientes + " clientes usan") + " la lista «" + l.getName() + "». "
                    + (uno ? "Cámbiale la lista, o desactívala para que pague" : "Cámbiales la lista, o desactívala para que paguen") + " el precio público.");
        }
        lists.delete(l);
    }

    // ── Precios propios ──────────────────────────────────────────────────

    @Transactional
    public Page<PriceListDtos.OwnPrice> ownPrices(Long id, @Nullable String q, int page, int size) {
        PriceList l = find(id);
        String patron = "%" + (q == null ? "" : q.strip().toLowerCase(Locale.ROOT)) + "%";
        Page<ProductPrice> hoja = prices.propios(l.getCompanyId(), id, patron,
                Pageable.from(Math.max(0, page), Math.clamp(size, 1, MAX_SIZE)));
        List<Long> ids = hoja.getContent().stream().map(ProductPrice::getProductId).distinct().toList();
        Map<Long, Product> porId = ids.isEmpty() ? Map.of() : products.findByCompanyIdAndIdIn(l.getCompanyId(), ids).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<Long, List<ProductSaleUnit>> unidades = saleUnits.of(ids);
        return hoja.map(x -> toResponse(l, x, porId.get(x.getProductId()), unidades.getOrDefault(x.getProductId(), List.of()).stream()
                .filter(u -> u.getId().equals(x.getSaleUnitId())).findFirst().orElse(null)));
    }

    @Transactional
    public PriceListDtos.OwnPrice setOwnPrice(Long id, PriceListDtos.OwnPriceRequest req) {
        PriceList l = find(id);
        Product p = products.findByIdAndCompanyId(req.productId(), l.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + req.productId() + " no encontrado"));
        ProductSaleUnit u = req.saleUnitId() == null ? null : saleUnits.forSale(p, req.saleUnitId());
        BigDecimal precio = req.price().setScale(2, RoundingMode.HALF_UP);
        BigDecimal publico = PriceRules.publico(p, u);
        if (precio.signum() <= 0) throw new IllegalStateException("El precio de " + p.getName() + " debe ser mayor que cero");
        if (precio.compareTo(publico) > 0) {
            throw new IllegalStateException("El precio público de " + p.getName() + " es Q " + publico.toPlainString()
                    + ": uno más alto en la lista no se cobraría, porque siempre se cobra el más bajo.");
        }
        ProductPrice x = prices.findByCompanyIdAndPriceListIdAndProductId(l.getCompanyId(), id, p.getId()).stream()
                .filter(y -> Objects.equals(y.getSaleUnitId(), req.saleUnitId()) && y.getMinQuantity().signum() == 0).findFirst().orElse(null);
        if (x == null) {
            x = prices.save(new ProductPrice(l.getCompanyId(), p.getId(), req.saleUnitId(), id, BigDecimal.ZERO, precio));
        } else {
            x.setPrice(precio);
            x = prices.update(x);
        }
        return toResponse(l, x, p, u);
    }

    /** El producto vuelve al porcentaje de la lista. */
    @Transactional
    public void deleteOwnPrice(Long id, Long priceId) {
        find(id);
        prices.delete(prices.findByIdAndCompanyIdAndPriceListId(priceId, tenant.getCompanyId(), id)
                .orElseThrow(() -> new ResourceNotFoundException("Precio " + priceId + " no encontrado")));
    }

    // ── Internos ─────────────────────────────────────────────────────────

    private void aplicar(PriceList l, PriceListDtos.Request req) {
        String nombre = req.name().strip();
        lists.findByCompanyIdOrderByName(l.getCompanyId()).stream()
                .filter(o -> !o.getId().equals(l.getId()) && o.getName().equalsIgnoreCase(nombre)).findFirst()
                .ifPresent(o -> { throw new IllegalStateException("Ya hay una lista que se llama «" + o.getName() + "»"); });
        BigDecimal pct = req.percentOff() == null ? BigDecimal.ZERO : req.percentOff().setScale(2, RoundingMode.HALF_UP);
        if (pct.signum() < 0 || pct.compareTo(CIEN) >= 0) {
            throw new IllegalStateException("El porcentaje de la lista va de 0 a menos de 100");
        }
        l.setName(nombre);
        l.setPercentOff(pct);
        if (req.active() != null) l.setActive(req.active());
    }

    private long clientes(Long id) {
        return conteo(lists.clientes(tenant.getCompanyId())).getOrDefault(id, 0L);
    }

    private static Map<Long, Long> conteo(List<Object[]> filas) {
        Map<Long, Long> out = new HashMap<>();
        for (Object[] f : filas) out.put(((Number) f[0]).longValue(), ((Number) f[1]).longValue());
        return out;
    }

    private PriceList find(Long id) {
        return lists.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Lista de precios " + id + " no encontrada"));
    }

    private static PriceListDtos.Response toResponse(PriceList l, long clientes, long propios) {
        return new PriceListDtos.Response(l.getId(), l.getName(), l.getPercentOff(), l.isActive(), clientes, propios);
    }

    private static PriceListDtos.OwnPrice toResponse(PriceList l, ProductPrice x, Product p, @Nullable ProductSaleUnit u) {
        BigDecimal publico = PriceRules.publico(p, u);
        return new PriceListDtos.OwnPrice(x.getId(), p.getId(), p.getSku(), p.getName(), x.getSaleUnitId(),
                u == null ? p.getUnit() : u.getName(), publico,
                PriceRules.price(publico, PriceRules.tiers(p, u, l, List.of()), BigDecimal.ONE), x.getPrice());
    }
}
