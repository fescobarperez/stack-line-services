package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductBarcode;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.repository.ProductBarcodeRepository;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.catalog.repository.ProductSaleUnitRepository;
import com.erp_maya.common.TenantContext;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Cómo se vende un producto: en qué unidades además de la de su existencia, y con
 * qué códigos de barras cada una.
 *
 * <p>La existencia se lleva en la unidad del producto, que debe ser la más pequeña
 * que se vende; las demás dicen cuántas de esas traen ({@code factor}).
 */
@Singleton
public class ProductSaleUnits {

    private static final int MAX_BARCODE = 64;
    private static final int MAX_BARCODES = 20;
    private static final int MAX_UNITS = 20;
    private static final int MAX_NAME = 40;
    /** Los decimales de `factor`: una pulgada trae 0.0254 metros. */
    private static final int DECIMALES_FACTOR = 6;
    private static final BigDecimal MAX_FACTOR = new BigDecimal("1000000");
    private static final BigDecimal MAX_PRICE = new BigDecimal("1000000000");

    private final ProductSaleUnitRepository units;
    private final ProductBarcodeRepository barcodes;
    private final ProductRepository products;
    private final TenantContext tenant;

    public ProductSaleUnits(ProductSaleUnitRepository units, ProductBarcodeRepository barcodes, ProductRepository products,
                            TenantContext tenant) {
        this.units = units;
        this.barcodes = barcodes;
        this.products = products;
        this.tenant = tenant;
    }

    // ── Cuentas ──────────────────────────────────────────────────────────

    /** Lo que esa cantidad vendida saca de la existencia, que guarda tres decimales. */
    public static BigDecimal inStock(BigDecimal quantity, BigDecimal factor) {
        return quantity.multiply(factor).setScale(SellStep.DECIMALES, RoundingMode.HALF_UP);
    }

    /** El precio de la unidad: el suyo o, si no tiene, el del producto por lo que trae. */
    public static BigDecimal price(Product p, ProductSaleUnit u) {
        if (u.getPrice() != null) return u.getPrice();
        BigDecimal base = p.getPrice() == null ? BigDecimal.ZERO : p.getPrice();
        return base.multiply(u.getFactor()).setScale(2, RoundingMode.HALF_UP);
    }

    // ── Leer ─────────────────────────────────────────────────────────────

    /** Las unidades de varios productos, también las que ya no se venden. */
    @Transactional
    public Map<Long, List<ProductSaleUnit>> of(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        return units.findByCompanyIdAndProductIdInOrderById(tenant.getCompanyId(), productIds).stream()
                .collect(Collectors.groupingBy(ProductSaleUnit::getProductId));
    }

    /** La unidad en que se vende un producto. Falla si es de otro o si ya no se vende así. */
    @Transactional
    public ProductSaleUnit forSale(Product p, Long unitId) {
        ProductSaleUnit u = units.findByIdAndCompanyId(unitId, tenant.getCompanyId())
                .filter(x -> x.getProductId().equals(p.getId()))
                .orElseThrow(() -> new IllegalStateException("La unidad elegida no es de " + p.getName()));
        if (!u.isActive()) {
            throw new IllegalStateException(p.getName() + " ya no se vende por " + u.getName()
                    + ". Cambia la unidad del renglón o quítalo.");
        }
        return u;
    }

    // ── Guardar la ficha ─────────────────────────────────────────────────

    /**
     * Deja las unidades y los códigos de barras como los pide la ficha. Lo que venga
     * nulo no se toca: una pantalla o integración que no conoce el campo no lo borra.
     */
    @Transactional
    public void sync(Product p, @Nullable List<String> codigos, @Nullable List<ProductRequest.SaleUnit> pedidas) {
        if (codigos == null && pedidas == null) return;
        List<ProductSaleUnit> actuales = units.findByCompanyIdAndProductIdInOrderById(p.getCompanyId(), List.of(p.getId()));
        Map<ProductSaleUnit, List<String>> quedan = new LinkedHashMap<>();   // con los códigos que se piden; nulo = los que ya tiene
        List<ProductSaleUnit> salen = new ArrayList<>();
        if (pedidas == null) {
            actuales.stream().filter(ProductSaleUnit::isActive).forEach(u -> quedan.put(u, null));
        } else {
            revisar(p, pedidas);
            Map<ProductRequest.SaleUnit, ProductSaleUnit> pares = emparejar(actuales, pedidas);
            actuales.stream().filter(u -> !pares.containsValue(u)).forEach(salen::add);
            pares.forEach((pedida, u) -> quedan.put(guardar(p, u, pedida), pedida.barcodes()));
        }
        syncBarcodes(p, codigos, quedan);
        quitar(salen);
    }

    /**
     * Cuál de las que ya tiene es cada una que se pide: la del mismo nombre (aunque
     * esté desactivada: así vuelve) y, si no hay, la que se renombró. Primero todos
     * los nombres; intercambiar dos no puede dejar repetido ninguno por el camino.
     */
    private static Map<ProductRequest.SaleUnit, ProductSaleUnit> emparejar(List<ProductSaleUnit> actuales,
                                                                           List<ProductRequest.SaleUnit> pedidas) {
        Map<ProductRequest.SaleUnit, ProductSaleUnit> out = new LinkedHashMap<>();
        Set<Long> tomadas = new HashSet<>();
        for (ProductRequest.SaleUnit x : pedidas) {
            ProductSaleUnit u = actuales.stream().filter(a -> a.getName().equalsIgnoreCase(x.name().strip())).findFirst().orElse(null);
            if (u != null) tomadas.add(u.getId());
            out.put(x, u);
        }
        for (Map.Entry<ProductRequest.SaleUnit, ProductSaleUnit> e : out.entrySet()) {
            if (e.getValue() != null || e.getKey().id() == null) continue;
            ProductSaleUnit u = actuales.stream().filter(a -> a.getId().equals(e.getKey().id()) && tomadas.add(a.getId()))
                    .findFirst().orElse(null);
            e.setValue(u);
        }
        return out;
    }

    private ProductSaleUnit guardar(Product p, @Nullable ProductSaleUnit actual, ProductRequest.SaleUnit pedida) {
        ProductSaleUnit u = actual == null ? new ProductSaleUnit() : actual;
        u.setCompanyId(p.getCompanyId());
        u.setProductId(p.getId());
        u.setName(pedida.name().strip());
        u.setFactor(pedida.factor());
        u.setPrice(pedida.price() == null ? null : pedida.price().setScale(2, RoundingMode.HALF_UP));
        u.setSellStep(paso(pedida));
        u.setPreferred(Boolean.TRUE.equals(pedida.preferred()));
        u.setActive(true);
        return actual == null ? units.save(u) : units.update(u);
    }

    /** Las que ya salieron en una venta se desactivan; las demás se borran. */
    private void quitar(List<ProductSaleUnit> salen) {
        if (salen.isEmpty()) return;
        Set<Long> usadas = new HashSet<>(units.usadas(salen.stream().map(ProductSaleUnit::getId).toList()));
        for (ProductSaleUnit u : salen) {
            if (!usadas.contains(u.getId())) {
                units.delete(u);
            } else if (u.isActive()) {
                u.setActive(false);
                u.setPreferred(false);
                units.update(u);
            }
        }
    }

    private static BigDecimal paso(ProductRequest.SaleUnit u) {
        return u.sellStep() == null ? BigDecimal.ONE : SellStep.valido(u.sellStep());
    }

    static void revisar(Product p, List<ProductRequest.SaleUnit> pedidas) {
        if (pedidas.size() > MAX_UNITS) {
            throw new IllegalStateException("Un producto admite hasta " + MAX_UNITS + " unidades de venta");
        }
        Set<String> nombres = new HashSet<>();
        for (ProductRequest.SaleUnit u : pedidas) {
            String nombre = u.name() == null ? "" : u.name().strip();
            if (nombre.isEmpty()) throw new IllegalStateException("Escribe el nombre de cada unidad de venta");
            if (nombre.length() > MAX_NAME) {
                throw new IllegalStateException("El nombre de una unidad admite hasta " + MAX_NAME + " caracteres: " + nombre);
            }
            if (p.getUnit() != null && nombre.equalsIgnoreCase(p.getUnit().strip())) {
                throw new IllegalStateException(p.getUnit().strip() + " ya es la unidad de la existencia; no hace falta agregarla");
            }
            if (!nombres.add(nombre.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("La unidad " + nombre + " está repetida");
            }
            if (u.factor() == null || u.factor().signum() <= 0) {
                throw new IllegalStateException("Escribe cuánto trae " + nombre + ": un número mayor que cero");
            }
            if (u.factor().stripTrailingZeros().scale() > DECIMALES_FACTOR || u.factor().compareTo(MAX_FACTOR) > 0) {
                throw new IllegalStateException("Lo que trae " + nombre + " admite hasta un millón y " + DECIMALES_FACTOR + " decimales");
            }
            if (u.price() != null && (u.price().signum() < 0 || u.price().compareTo(MAX_PRICE) > 0)) {
                throw new IllegalStateException("El precio de " + nombre + " no es válido");
            }
            if (inStock(paso(u), u.factor()).signum() == 0) {
                throw new IllegalStateException(nombre + " trae muy poco: la existencia guarda 3 decimales y vender una no descontaría nada. "
                        + "Lleva la existencia en la unidad más pequeña que vendes.");
            }
        }
        if (pedidas.stream().filter(u -> Boolean.TRUE.equals(u.preferred())).count() > 1) {
            throw new IllegalStateException("Solo una unidad puede ser la que propone la caja");
        }
    }

    // ── Códigos de barras ────────────────────────────────────────────────

    /** Un código y de quién es dentro del producto: una unidad, o nulo si es del producto. */
    private record Codigo(String code, @Nullable Long unitId) {}

    /** Al escanear no hay a quién preguntarle: un código dice un solo producto y una sola unidad. */
    private void syncBarcodes(Product p, @Nullable List<String> delProducto, Map<ProductSaleUnit, List<String>> porUnidad) {
        Long companyId = p.getCompanyId();
        List<ProductBarcode> actuales = barcodes.findByCompanyIdAndProductIdInOrderById(companyId, List.of(p.getId()));
        Map<String, Codigo> quedan = new LinkedHashMap<>();
        juntar(quedan, delProducto == null ? deUnidad(actuales, null) : codigos(delProducto), null);
        porUnidad.forEach((u, pedidos) -> {
            List<String> suyos = pedidos == null ? deUnidad(actuales, u.getId()) : codigos(pedidos);
            suyos.stream().filter(c -> c.equalsIgnoreCase(p.getSku())).findFirst().ifPresent(c -> {
                throw new IllegalStateException("El código " + c + " es el SKU del producto; " + u.getName() + " necesita otro");
            });
            juntar(quedan, suyos, u.getId());
        });

        List<ProductBarcode> sobran = new ArrayList<>();
        for (ProductBarcode b : actuales) {
            Codigo queda = quedan.remove(clave(b.getCode()));
            if (queda == null) {
                sobran.add(b);
            } else if (!Objects.equals(queda.unitId(), b.getSaleUnitId())) {
                b.setSaleUnitId(queda.unitId());
                barcodes.update(b);
            }
        }
        for (Codigo nuevo : quedan.values()) {
            barcodes.findByCompanyIdAndCodeIgnoreCase(companyId, nuevo.code()).stream().findFirst().ifPresent(b -> {
                throw new IllegalStateException("El código " + nuevo.code() + " ya es de " + nombreDe(b.getProductId()));
            });
            products.findBySkuAndCompanyId(nuevo.code(), companyId).filter(o -> !o.getId().equals(p.getId())).ifPresent(o -> {
                throw new IllegalStateException("El código " + nuevo.code() + " es el SKU de " + o.getName());
            });
            barcodes.save(new ProductBarcode(companyId, p.getId(), nuevo.unitId(), nuevo.code()));
        }
        // Antes que sus unidades: la base borra los códigos junto con la unidad.
        barcodes.deleteAll(sobran);
    }

    private static List<String> deUnidad(List<ProductBarcode> actuales, @Nullable Long unitId) {
        return actuales.stream().filter(b -> Objects.equals(b.getSaleUnitId(), unitId)).map(ProductBarcode::getCode).toList();
    }

    private static void juntar(Map<String, Codigo> quedan, List<String> codigos, @Nullable Long unitId) {
        for (String c : codigos) {
            if (quedan.putIfAbsent(clave(c), new Codigo(c, unitId)) != null) {
                throw new IllegalStateException("El código " + c + " está en dos unidades del producto; déjalo en una");
            }
        }
    }

    private static String clave(String codigo) {
        return codigo.toUpperCase(Locale.ROOT);
    }

    /** Los códigos como se guardan: sin espacios (algunos lectores y listas los ponen), sin vacíos y sin repetir. */
    static List<String> codigos(List<String> pedidos) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String p : pedidos) {
            String codigo = p == null ? "" : p.replaceAll("\\s+", "");
            if (codigo.isEmpty()) continue;
            if (codigo.length() > MAX_BARCODE) {
                throw new IllegalStateException("Un código de barras admite hasta " + MAX_BARCODE + " caracteres: " + codigo);
            }
            out.putIfAbsent(clave(codigo), codigo);
        }
        if (out.size() > MAX_BARCODES) {
            throw new IllegalStateException("Un producto admite hasta " + MAX_BARCODES + " códigos de barras");
        }
        return List.copyOf(out.values());
    }

    /** De otro producto, el código de barras que choca con un SKU. */
    @Transactional
    public void ensureNotBarcode(String sku, @Nullable Long productId) {
        Optional<ProductBarcode> b = barcodes.findByCompanyIdAndCodeIgnoreCase(tenant.getCompanyId(), sku.strip()).stream()
                .filter(x -> !x.getProductId().equals(productId) || x.getSaleUnitId() != null).findFirst();
        if (b.isEmpty()) return;
        throw new IllegalStateException("El SKU " + sku + " es el código de barras de " + (b.get().getProductId().equals(productId)
                ? "una de sus unidades de venta" : nombreDe(b.get().getProductId())));
    }

    private String nombreDe(Long productId) {
        return products.findByIdAndCompanyId(productId, tenant.getCompanyId()).map(Product::getName).orElse("otro producto");
    }
}
