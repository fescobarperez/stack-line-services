package com.erp_maya.pricing.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.service.SellStep;
import com.erp_maya.common.TenantContext;
import com.erp_maya.pricing.domain.ProductPrice;
import com.erp_maya.pricing.repository.ProductPriceRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** El precio por volumen de la ficha del producto: «desde 12 unidades, Q 5.90», para todos los clientes. */
@Singleton
public class VolumePrices {

    private static final int MAX = 10;
    private static final BigDecimal MAX_CANTIDAD = new BigDecimal("1000000");

    private final ProductPriceRepository prices;
    private final TenantContext tenant;

    public VolumePrices(ProductPriceRepository prices, TenantContext tenant) {
        this.prices = prices;
        this.tenant = tenant;
    }

    /** Los de varios productos, de menor a mayor cantidad. */
    @Transactional
    public Map<Long, List<ProductPrice>> of(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        return prices.findByCompanyIdAndProductIdInAndPriceListIdIsNullOrderByMinQuantity(tenant.getCompanyId(), productIds)
                .stream().collect(Collectors.groupingBy(ProductPrice::getProductId));
    }

    /**
     * Los deja como los pide la ficha. Lo que venga nulo no se toca, igual que los códigos de barras.
     *
     * @param unidades las que quedaron guardadas; las nuevas se reconocen por su nombre
     */
    @Transactional
    public void sync(Product p, List<ProductSaleUnit> unidades, @Nullable List<ProductRequest.VolumePrice> delProducto,
                     @Nullable List<ProductRequest.SaleUnit> porUnidad) {
        if (delProducto == null && porUnidad == null) return;
        List<ProductPrice> actuales = prices.findByCompanyIdAndProductIdInAndPriceListIdIsNullOrderByMinQuantity(
                p.getCompanyId(), List.of(p.getId()));
        if (delProducto != null) dejar(p, null, actuales, delProducto);
        if (porUnidad == null) return;
        for (ProductRequest.SaleUnit pedida : porUnidad) {
            if (pedida.volumePrices() == null) continue;
            unidades.stream().filter(u -> u.isActive() && u.getName().equalsIgnoreCase(pedida.name().strip())).findFirst()
                    .ifPresent(u -> dejar(p, u, actuales, pedida.volumePrices()));
        }
    }

    private void dejar(Product p, @Nullable ProductSaleUnit u, List<ProductPrice> actuales, List<ProductRequest.VolumePrice> pedidos) {
        revisar(u == null ? p.getName() : p.getName() + " (" + u.getName() + ")", PriceRules.publico(p, u), pedidos);
        Long unidad = u == null ? null : u.getId();
        List<ProductPrice> sobran = new ArrayList<>(actuales.stream().filter(x -> Objects.equals(x.getSaleUnitId(), unidad)).toList());
        for (ProductRequest.VolumePrice v : pedidos) {
            BigDecimal precio = v.price().setScale(2, RoundingMode.HALF_UP);
            ProductPrice ya = sobran.stream().filter(x -> x.getMinQuantity().compareTo(v.minQuantity()) == 0).findFirst().orElse(null);
            if (ya == null) {
                prices.save(new ProductPrice(p.getCompanyId(), p.getId(), unidad, null, v.minQuantity(), precio));
                continue;
            }
            sobran.remove(ya);
            if (ya.getPrice().compareTo(precio) != 0) {
                ya.setPrice(precio);
                prices.update(ya);
            }
        }
        prices.deleteAll(sobran);
    }

    /**
     * Un escalón que no baja el precio no haría nada: se cobra siempre el más bajo. Se
     * avisa al guardar para que nadie crea que está dando un precio que no se aplica.
     */
    static void revisar(String nombre, BigDecimal publico, List<ProductRequest.VolumePrice> pedidos) {
        if (pedidos.size() > MAX) {
            throw new IllegalStateException("Un producto admite hasta " + MAX + " precios por volumen en cada unidad");
        }
        List<ProductRequest.VolumePrice> orden = new ArrayList<>(pedidos);
        for (ProductRequest.VolumePrice v : orden) {
            if (v.minQuantity() == null || v.price() == null) {
                throw new IllegalStateException("Completa la cantidad y el precio por volumen de " + nombre);
            }
            SellStep.revisarCantidad(nombre + " en su precio por volumen", v.minQuantity());
            if (v.minQuantity().compareTo(MAX_CANTIDAD) > 0) {
                throw new IllegalStateException("La cantidad del precio por volumen de " + nombre + " es demasiado grande");
            }
            if (v.price().setScale(2, RoundingMode.HALF_UP).signum() <= 0) {
                throw new IllegalStateException("El precio por volumen de " + nombre + " debe ser mayor que cero");
            }
        }
        orden.sort(Comparator.comparing(ProductRequest.VolumePrice::minQuantity));
        BigDecimal anterior = publico;
        BigDecimal desde = null;
        for (ProductRequest.VolumePrice v : orden) {
            String cantidad = v.minQuantity().stripTrailingZeros().toPlainString();
            if (desde != null && v.minQuantity().compareTo(desde) == 0) {
                throw new IllegalStateException(nombre + " tiene dos precios desde " + cantidad + "; deja uno");
            }
            if (v.price().compareTo(anterior) >= 0) {
                throw new IllegalStateException("Desde " + cantidad + ", el precio de " + nombre + " debe ser menor que Q "
                        + anterior.toPlainString() + (desde == null ? ", que es el público" : ", que es el de menos cantidad"));
            }
            anterior = v.price();
            desde = v.minQuantity();
        }
    }
}
