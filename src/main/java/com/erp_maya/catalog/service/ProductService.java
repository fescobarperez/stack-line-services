package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductBarcode;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.domain.ProductSupplier;
import com.erp_maya.catalog.domain.ProductSupplierPrice;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.dto.ProductReviewDtos;
import com.erp_maya.catalog.dto.ProductSummary;
import com.erp_maya.catalog.dto.ProductSupplierDtos;
import com.erp_maya.catalog.repository.CategoryRepository;
import com.erp_maya.catalog.repository.ProductBarcodeRepository;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.catalog.repository.ProductSupplierPriceRepository;
import com.erp_maya.catalog.repository.ProductSupplierRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.partner.domain.Supplier;
import com.erp_maya.partner.repository.SupplierRepository;
import com.erp_maya.pricing.domain.ProductPrice;
import com.erp_maya.pricing.service.VolumePrices;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Lógica de negocio de productos. Todo queda acotado al inquilino actual. */
@Singleton
public class ProductService {

    private final ProductRepository products;
    private final CategoryRepository categories;
    private final ProductSupplierRepository productSuppliers;
    private final ProductSupplierPriceRepository priceHistory;
    private final SupplierRepository suppliers;
    private final StockService stockService;
    private final ProductBarcodeRepository barcodes;
    private final ProductSaleUnits saleUnits;
    private final VolumePrices volumePrices;
    private final ProductSearch search;
    private final TenantContext tenant;

    public ProductService(ProductRepository products, CategoryRepository categories,
                          ProductSupplierRepository productSuppliers,
                          ProductSupplierPriceRepository priceHistory, SupplierRepository suppliers,
                          StockService stockService, ProductBarcodeRepository barcodes, ProductSaleUnits saleUnits,
                          VolumePrices volumePrices, ProductSearch search, TenantContext tenant) {
        this.volumePrices = volumePrices;
        this.barcodes = barcodes;
        this.saleUnits = saleUnits;
        this.search = search;
        this.products = products;
        this.categories = categories;
        this.productSuppliers = productSuppliers;
        this.priceHistory = priceHistory;
        this.suppliers = suppliers;
        this.stockService = stockService;
        this.tenant = tenant;
    }

    @Transactional
    public Page<ProductResponse> list(String search, Pageable pageable) {
        return list(search, null, pageable);
    }

    /**
     * `itemType` nulo devuelve todo; el POS pide 'sellable'.
     *
     * Lleva @Transactional propia: la llamada desde el otro `list` es interna y
     * no pasa por el proxy, así que sin esto no habría sesión y el Category
     * perezoso fallaría al mapear la respuesta.
     */
    @Transactional
    public Page<ProductResponse> list(String search, String itemType, Pageable pageable) {
        return list(search, itemType, null, pageable);
    }

    /**
     * `review` nulo = el catálogo normal (sin propuestos del asistente);
     * `pending` o `discarded` = solo esos, para la bandeja de revisión.
     * `itemType` nulo devuelve todo; el POS pide 'sellable'.
     */
    @Transactional
    public Page<ProductResponse> list(String search, String itemType, String review, Pageable pageable) {
        return list(search, itemType, review, null, pageable);
    }

    /**
     * Con `categoryId`: los de esa categoría y sus subcategorías (el
     * planificador muestra una categoría con todo lo que cuelga de ella). Se
     * combina con `itemType` y con `search`.
     */
    @Transactional
    public Page<ProductResponse> list(String search, String itemType, String review, Long categoryId, Pageable pageable) {
        return list(search, itemType, review, categoryId, null, pageable);
    }

    /**
     * Con {@code stock} ({@code ok}, {@code low}, {@code out}) o con un orden en
     * {@code pageable} ({@code ?sort=price,desc}), la lista la arma la búsqueda:
     * las tablas ya no necesitan tener todo el catálogo para ordenar o filtrar.
     */
    @Transactional
    public Page<ProductResponse> list(String search, String itemType, String review, Long categoryId, String stock,
                                      Pageable pageable) {
        Long companyId = tenant.getCompanyId();
        if (review != null && !review.isBlank()) {
            if (!List.of(Product.REVIEW_PENDING, Product.REVIEW_DISCARDED).contains(review)) {
                throw new IllegalStateException("Estado de revisión no válido: " + review);
            }
            return pagina(products.findByCompanyIdAndReviewStatusOrderByIdAsc(companyId, review, pageable));
        }
        List<Long> categorias = categoryId == null ? null : categoriaYSubcategorias(categoryId);
        ProductSearch.Order orden = pageable.getSort().getOrderBy().stream().findFirst()
                .map(o -> new ProductSearch.Order(o.getProperty(), !o.isAscending())).orElse(null);
        String existencia = vacioANulo(stock);
        boolean conTexto = search != null && !search.isBlank();
        if (orden == null && existencia != null && !conTexto) orden = new ProductSearch.Order("name", false);
        if (orden != null || conTexto) {
            // Sin `size` se piden todos los que coinciden, como en el catálogo completo.
            int size = pageable.isUnpaged() ? Integer.MAX_VALUE : pageable.getSize();
            ProductSearch.Found f = this.search.find(new ProductSearch.Filter(search, itemType, categorias, false, null, existencia), orden,
                    pageable.isUnpaged() ? 0 : pageable.getNumber(), size);
            return pagina(Page.of(inOrder(f.ids()), pageable, f.total()));
        }
        boolean hasType = itemType != null && !itemType.isBlank();
        if (categorias != null) {
            return pagina(hasType ? products.enCategoriasPorTipo(companyId, categorias, itemType, pageable)
                    : products.enCategorias(companyId, categorias, pageable));
        }
        return pagina(hasType ? products.findByCompanyIdAndItemTypeAndReviewStatusIsNullOrderByIdAsc(companyId, itemType, pageable)
                : products.findByCompanyIdAndReviewStatusIsNullOrderByIdAsc(companyId, pageable));
    }

    /** Los totales de esa misma lista. */
    @Transactional
    public ProductSummary summary(String search, String itemType, Long categoryId, String stock) {
        return this.search.summary(new ProductSearch.Filter(search, itemType,
                categoryId == null ? null : categoriaYSubcategorias(categoryId), false, null, vacioANulo(stock)));
    }

    private static String vacioANulo(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** Una categoría y las que cuelgan de ella; no encontrada si no es de la empresa. */
    @Transactional
    public List<Long> categoriaYSubcategorias(Long categoryId) {
        List<Long> ids = conSubcategorias(categories.findByCompanyId(tenant.getCompanyId()), categoryId);
        if (ids.isEmpty()) throw new ResourceNotFoundException("Categoría " + categoryId + " no encontrada");
        return ids;
    }

    /** Esos productos, en el orden en que se piden. */
    @Transactional
    public List<Product> inOrder(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        Map<Long, Product> porId = products.findByCompanyIdAndIdIn(tenant.getCompanyId(), ids).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        return ids.stream().map(porId::get).filter(Objects::nonNull).toList();
    }

    @Transactional
    public ProductReviewDtos.PendingCount pendingCount() {
        return new ProductReviewDtos.PendingCount(
                products.countByCompanyIdAndReviewStatus(tenant.getCompanyId(), Product.REVIEW_PENDING));
    }

    /**
     * Producto que propone el asistente: sin precio, bajo pedido y pendiente
     * de revisión. Si ya hay uno con el mismo nombre (en el catálogo o
     * propuesto antes), devuelve ese en vez de duplicarlo.
     */
    @Transactional
    public ProductResponse propose(ProductReviewDtos.Proposal req) {
        Long companyId = tenant.getCompanyId();
        String nombre = req.name().trim();
        List<Product> iguales = products.mismoNombre(companyId, nombre);
        // Primero el del catálogo: si existe, no hay nada que proponer.
        Optional<Product> existente = iguales.stream().filter(x -> x.getReviewStatus() == null).findFirst()
                .or(() -> iguales.stream().findFirst());
        if (existente.isPresent()) {
            return toResponse(existente.get());
        }
        Product p = new Product();
        p.setCompanyId(companyId);
        p.setSku(skuProvisional(companyId));
        p.setName(nombre);
        p.setItemType("sellable");
        // Se fabrica a la medida: no lleva existencias.
        p.setTracksStock(Boolean.FALSE);
        p.setMinStock(BigDecimal.ZERO);
        p.setPurchaseFactor(BigDecimal.ONE);
        p.setUnit("Unidad");
        p.setSellStep(pasoDeLaUnidad(p.getUnit()));
        // price y cost son NOT NULL en la tabla: el DEFAULT 0 solo aplica si la
        // columna se omite, y el INSERT la manda en null. Sin precio = 0; el
        // asesor se lo pone al aprobarlo y la linea queda «por cotizar».
        p.setPrice(BigDecimal.ZERO);
        p.setCost(BigDecimal.ZERO);
        p.setStatus("active");
        p.setCategory(categoriaPorNombre(companyId, req.category()));
        p.setHeight(medida(req.height(), "alto"));
        p.setWidth(medida(req.width(), "ancho"));
        p.setDepth(medida(req.depth(), "profundidad"));
        boolean conMedidas = p.getHeight() != null || p.getWidth() != null || p.getDepth() != null;
        p.setDimensionUnit(!conMedidas ? null
                : req.dimensionUnit() == null || req.dimensionUnit().isBlank() ? "m" : req.dimensionUnit().trim());
        p.setOrigin(Product.ORIGIN_ASSISTANT);
        p.setReviewStatus(Product.REVIEW_PENDING);
        p.setReviewNotes(req.notes() == null || req.notes().isBlank() ? null : req.notes().trim());
        return guardado(products.save(p));
    }

    /**
     * Producto nuevo que trae una factura de compra registrada con el
     * asistente. Entra con el costo de la factura y sin precio de venta: queda
     * pendiente de revisión para que alguien le ponga precio, igual que los
     * que propone el asistente al cotizar.
     *
     * @param lotControl none · lot · lot_expiry (si la factura traía lote)
     */
    @Transactional
    public Product createFromPurchase(String name, String unit, Long categoryId, String itemType,
                                      BigDecimal cost, String lotControl, String notes) {
        Long companyId = tenant.getCompanyId();
        Product p = new Product();
        p.setCompanyId(companyId);
        p.setSku(skuProvisional(companyId));
        p.setName(name.trim());
        p.setItemType(itemType == null || itemType.isBlank() ? "sellable" : itemType.trim());
        p.setTracksStock(!"service".equals(p.getItemType()));
        p.setMinStock(BigDecimal.ZERO);
        p.setPurchaseFactor(BigDecimal.ONE);
        p.setUnit(unit == null || unit.isBlank() ? "Unidad" : unit.trim());
        p.setSellStep(pasoDeLaUnidad(p.getUnit()));
        p.setPrice(BigDecimal.ZERO);
        p.setCost(cost != null && cost.signum() > 0 ? cost : BigDecimal.ZERO);
        p.setStatus("active");
        if (categoryId != null) {
            p.setCategory(resolveCategory(categoryId));
        }
        p.setLotControl(lotControl == null || lotControl.isBlank() ? "none" : lotControl);
        p.setOrigin(Product.ORIGIN_ASSISTANT);
        p.setReviewStatus(Product.REVIEW_PENDING);
        p.setReviewNotes(notes == null || notes.isBlank() ? null : notes.trim());
        Product saved = products.save(p);
        search.refresh(saved.getId());
        return saved;
    }

    /**
     * Anota el costo con que el proveedor facturó el producto: crea la
     * relación si no existía y si existía actualiza su costo (con su historial
     * de precios). Es lo que después permite reconocer el producto en la
     * siguiente factura del mismo proveedor.
     */
    @Transactional
    public void rememberSupplierCost(Long productId, Long supplierId, BigDecimal unitCost) {
        if (unitCost == null || unitCost.signum() <= 0) return;
        Long companyId = tenant.getCompanyId();
        BigDecimal costo = unitCost.setScale(2, java.math.RoundingMode.HALF_UP);
        if (costo.signum() <= 0) return;
        if (productSuppliers.findByCompanyIdAndProductIdAndSupplierId(companyId, productId, supplierId).isPresent()) {
            updateSupplier(productId, supplierId, new ProductSupplierDtos.Update(costo, null));
        } else {
            addSupplier(productId, new ProductSupplierDtos.Request(supplierId, costo, null));
        }
    }

    /** Aprobar (con precio) o descartar un producto que propuso el asistente. */
    @Transactional
    public ProductResponse review(Long id, ProductReviewDtos.Review req) {
        Product p = find(id);
        if (!p.isPendingReview()) {
            throw new IllegalStateException("El producto no está pendiente de revisión");
        }
        switch (req.action()) {
            case ProductReviewDtos.Review.APPROVE -> {
                if (req.price() == null || req.price().signum() <= 0) {
                    throw new IllegalStateException("Para aprobarlo hay que ponerle un precio mayor que cero");
                }
                if (req.sku() != null && !req.sku().isBlank()) {
                    ensureSkuAvailable(req.sku().trim(), p.getId());
                    p.setSku(req.sku().trim());
                }
                if (req.categoryId() != null) {
                    p.setCategory(resolveCategory(req.categoryId()));
                }
                p.setPrice(req.price());
                p.setReviewStatus(null);
            }
            case ProductReviewDtos.Review.DISCARD -> p.setReviewStatus(Product.REVIEW_DISCARDED);
            default -> throw new IllegalStateException("Acción no válida: " + req.action());
        }
        return guardado(products.update(p));
    }

    /** ASIS-XXXXXX: provisional hasta que el asesor le ponga el suyo. */
    private String skuProvisional(Long companyId) {
        for (int intento = 0; intento < 5; intento++) {
            String sku = "ASIS-" + Long.toString(java.util.concurrent.ThreadLocalRandom.current()
                    .nextLong(0x1000000L, 0x10000000L), 36).toUpperCase(java.util.Locale.ROOT);
            if (products.findBySkuAndCompanyId(sku, companyId).isEmpty()) {
                return sku;
            }
        }
        throw new IllegalStateException("No se pudo generar un SKU provisional");
    }

    /** Categoría por nombre, sin distinguir mayúsculas ni tildes; null si no existe. */
    private Category categoriaPorNombre(Long companyId, String nombre) {
        if (nombre == null || nombre.isBlank()) {
            return null;
        }
        String buscado = normalizar(nombre);
        return categories.findByCompanyId(companyId).stream()
                .filter(c -> c.getName() != null && normalizar(c.getName()).equals(buscado))
                .findFirst().orElse(null);
    }

    static String normalizar(String texto) {
        return java.text.Normalizer.normalize(texto.trim().toLowerCase(java.util.Locale.ROOT),
                java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }

    @Transactional
    public ProductResponse get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public ProductResponse create(ProductRequest req) {
        ensureSkuAvailable(req.sku(), null);
        Product p = new Product();
        p.setCompanyId(tenant.getCompanyId());
        apply(p, req);
        if (req.sellStep() == null) p.setSellStep(pasoDeLaUnidad(p.getUnit()));
        Product saved = products.save(p);
        syncSupplier(saved, req, true);
        saleUnits.sync(saved, req.barcodes(), req.saleUnits());
        syncVolumen(saved, req);
        return guardado(products.update(saved));
    }

    @Transactional
    public ProductResponse addSupplier(Long productId, ProductSupplierDtos.Request req) {
        Product product = find(productId);
        Long companyId = tenant.getCompanyId();
        Supplier supplier = suppliers.findByIdAndCompanyId(req.supplierId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor " + req.supplierId() + " no encontrado"));
        List<ProductSupplier> existing = productSuppliers
                .findByCompanyIdAndProductIdOrderByPreferredDesc(companyId, productId);
        if (productSuppliers.findByCompanyIdAndProductIdAndSupplierId(companyId, productId, supplier.getId()).isPresent()) {
            throw new IllegalStateException("El proveedor ya está asociado a este producto");
        }
        boolean preferred = req.preferred() != null ? req.preferred() : existing.isEmpty();
        if (preferred) {
            existing.forEach(relation -> {
                relation.setPreferred(false);
                productSuppliers.save(relation);
            });
        }
        ProductSupplier relation = new ProductSupplier();
        relation.setCompanyId(companyId);
        relation.setProductId(productId);
        relation.setSupplierId(supplier.getId());
        relation.setUnitCost(req.unitCost());
        relation.setPreferred(preferred);
        productSuppliers.save(relation);
        registrarPrecio(relation, null);
        if (preferred || product.getCost() == null || product.getCost().signum() <= 0) {
            product.setCost(req.unitCost());
            products.update(product);
        }
        return toResponse(product);
    }

    /**
     * Cambia el costo o la preferencia de un proveedor ya asociado.
     *
     * Sin esto la relación era de solo alta: la única forma de mover un costo
     * era el PUT del producto, que solo alcanza al proveedor preferido.
     */
    @Transactional
    public ProductResponse updateSupplier(Long productId, Long supplierId, ProductSupplierDtos.Update req) {
        Product product = find(productId);
        Long companyId = tenant.getCompanyId();
        ProductSupplier relation = productSuppliers
                .findByCompanyIdAndProductIdAndSupplierId(companyId, productId, supplierId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El proveedor " + supplierId + " no está asociado a este producto"));
        BigDecimal costoAnterior = relation.getUnitCost();
        relation.setUnitCost(req.unitCost());
        boolean preferred = req.preferred() != null ? req.preferred() : relation.getPreferred();
        if (preferred && !Boolean.TRUE.equals(relation.getPreferred())) {
            desmarcarPreferidos(companyId, productId, relation.getId());
        }
        relation.setPreferred(preferred);
        productSuppliers.save(relation);
        registrarPrecio(relation, costoAnterior);
        if (preferred) {
            product.setCost(req.unitCost());
            products.update(product);
        }
        return toResponse(product);
    }

    /**
     * Rompe la asociación producto–proveedor.
     *
     * Una materia prima no puede quedarse sin proveedor: es la misma invariante
     * que `syncSupplier` exige al crearla. Y si se va el preferido, otro toma
     * su lugar, porque el costo del producto sale de ahí.
     */
    @Transactional
    public ProductResponse removeSupplier(Long productId, Long supplierId) {
        Product product = find(productId);
        Long companyId = tenant.getCompanyId();
        ProductSupplier relation = productSuppliers
                .findByCompanyIdAndProductIdAndSupplierId(companyId, productId, supplierId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El proveedor " + supplierId + " no está asociado a este producto"));
        List<ProductSupplier> restantes = productSuppliers
                .findByCompanyIdAndProductIdOrderByPreferredDesc(companyId, productId)
                .stream().filter(otra -> !otra.getId().equals(relation.getId())).toList();
        if (restantes.isEmpty() && "raw_material".equalsIgnoreCase(product.getItemType())) {
            throw new IllegalStateException("Una materia prima debe conservar al menos un proveedor");
        }
        boolean eraPreferido = Boolean.TRUE.equals(relation.getPreferred());
        productSuppliers.delete(relation);
        if (eraPreferido && !restantes.isEmpty()) {
            ProductSupplier sucesor = restantes.get(0);
            sucesor.setPreferred(true);
            productSuppliers.save(sucesor);
            product.setCost(sucesor.getUnitCost());
            products.update(product);
        }
        return toResponse(product);
    }

    /** Catálogo que vende un proveedor: la relación leída desde el otro extremo. */
    @Transactional
    public List<ProductResponse> listBySupplier(Long supplierId) {
        Long companyId = tenant.getCompanyId();
        suppliers.findByIdAndCompanyId(supplierId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor " + supplierId + " no encontrado"));
        return toResponses(inOrder(productSuppliers.findByCompanyIdAndSupplierIdOrderByProductId(companyId, supplierId)
                .stream().map(ProductSupplier::getProductId).toList()));
    }

    /**
     * Deja constancia del precio de la relación: cierra el vigente y abre uno
     * nuevo. Sin cambio de costo no escribe nada, para no llenar el historial
     * de filas idénticas cuando solo se cambió el proveedor preferido.
     *
     * Si el precio vigente nació en este mismo instante —crear y corregir
     * dentro de la misma transacción— se corrige en el sitio en vez de
     * cerrarlo: la tabla exige valid_until > valid_from y con dos escrituras
     * simultáneas esa restricción reventaría.
     */
    private void registrarPrecio(ProductSupplier relation, BigDecimal costoAnterior) {
        BigDecimal nuevo = relation.getUnitCost();
        if (nuevo == null || nuevo.signum() <= 0) return;
        if (costoAnterior != null && costoAnterior.compareTo(nuevo) == 0) return;

        Instant ahora = Instant.now();
        List<ProductSupplierPrice> vigentes = priceHistory
                .findByCompanyIdAndProductSupplierIdAndValidUntilIsNull(
                        relation.getCompanyId(), relation.getId());
        for (ProductSupplierPrice vigente : vigentes) {
            if (!vigente.getValidFrom().isBefore(ahora)) {
                vigente.setUnitCost(nuevo);
                priceHistory.update(vigente);
                return;
            }
            vigente.setValidUntil(ahora);
            priceHistory.update(vigente);
        }
        ProductSupplierPrice fila = new ProductSupplierPrice();
        fila.setCompanyId(relation.getCompanyId());
        fila.setProductSupplierId(relation.getId());
        fila.setUnitCost(nuevo);
        fila.setValidFrom(ahora);
        priceHistory.save(fila);
    }

    private void desmarcarPreferidos(Long companyId, Long productId, Long exceptoId) {
        productSuppliers.findByCompanyIdAndProductIdOrderByPreferredDesc(companyId, productId).stream()
                .filter(otra -> !otra.getId().equals(exceptoId))
                .filter(otra -> Boolean.TRUE.equals(otra.getPreferred()))
                .forEach(otra -> { otra.setPreferred(false); productSuppliers.save(otra); });
    }

    @Transactional
    public ProductResponse update(Long id, ProductRequest req) {
        Product p = find(id);
        ensureSkuAvailable(req.sku(), id);
        apply(p, req);
        syncSupplier(p, req, false);
        saleUnits.sync(p, req.barcodes(), req.saleUnits());
        syncVolumen(p, req);
        return guardado(products.update(p));
    }

    @Transactional
    public ProductResponse moveToCategory(Long id, Long categoryId) {
        Product product = find(id);
        product.setCategory(resolveCategory(categoryId));
        return guardado(products.update(product));
    }

    @Transactional
    public void delete(Long id) {
        products.delete(find(id));
    }

    private void apply(Product p, ProductRequest req) {
        p.setSku(req.sku());
        p.setName(req.name());
        p.setPrice(req.price());
        p.setCost(req.cost());
        p.setUnit(req.unit());
        // Tipo de artículo; por omisión vendible, que es como se comportaba todo.
        String type = req.itemType() == null || req.itemType().isBlank() ? "sellable" : req.itemType();
        if (!List.of("sellable", "raw_material", "service").contains(type)) {
            throw new IllegalStateException("Tipo de artículo no válido: " + type);
        }
        p.setItemType(type);
        // Un servicio no lleva existencias salvo que se diga lo contrario.
        p.setTracksStock(req.tracksStock() != null ? req.tracksStock() : !"service".equals(type));
        // La columna es NOT NULL: sin este respaldo, crear un producto sin
        // mínimo revienta con violación de restricción (bug preexistente).
        p.setMinStock(req.minStock() != null ? req.minStock() : BigDecimal.ZERO);
        // Factor 1 = se compra como se guarda, que es el caso de casi todo.
        p.setPurchaseUnit(req.purchaseUnit());
        p.setPurchaseFactor(req.purchaseFactor() != null && req.purchaseFactor().signum() > 0
                ? req.purchaseFactor() : BigDecimal.ONE);
        p.setStatus(req.status() != null ? req.status() : "active");
        p.setCategory(resolveCategory(req.categoryId()));
        p.setHeight(medida(req.height(), "alto"));
        p.setWidth(medida(req.width(), "ancho"));
        p.setDepth(medida(req.depth(), "profundidad"));
        boolean conMedidas = p.getHeight() != null || p.getWidth() != null || p.getDepth() != null;
        p.setDimensionUnit(!conMedidas ? null
                : req.dimensionUnit() == null || req.dimensionUnit().isBlank() ? "m" : req.dimensionUnit().trim());
        p.setDescription(descripcion(p.getDescription(), req.description()));
        // Control de lotes: nulo no lo toca. Quitarlo con existencias en lotes,
        // o ponerlo a algo sin existencias, se rechaza antes de guardar.
        if (req.lotControl() != null && !req.lotControl().isBlank()) {
            String control = req.lotControl().trim().toLowerCase();
            stockService.checkLotControlChange(p, control);
            p.setLotControl(control);
        } else if (p.getLotControl() == null) {
            p.setLotControl("none");
        }
        if (Boolean.FALSE.equals(p.getTracksStock()) && p.usesLots()) {
            throw new IllegalStateException(p.getName() + " no lleva existencias: no puede manejar lotes");
        }
        // Semáforo propio del insumo: nulo = el de la empresa.
        Integer critico = dias(req.expiryCriticalDays(), "vence pronto");
        Integer atencion = dias(req.expiryWarningDays(), "atención");
        if (critico != null && atencion != null && atencion < critico) {
            throw new IllegalStateException("Los días de atención no pueden ser menos que los de «vence pronto».");
        }
        p.setExpiryCriticalDays(critico);
        p.setExpiryWarningDays(atencion);
        if (req.vaccine() != null) p.setVaccine(req.vaccine());
        if (req.brand() != null) p.setBrand(marca(req.brand()));
        if (req.sellStep() != null) p.setSellStep(SellStep.valido(req.sellStep()));
    }

    private static String marca(String pedida) {
        String limpia = pedida.strip();
        return limpia.isEmpty() ? null : limpia.substring(0, Math.min(limpia.length(), 80));
    }

    /** Con lo que nace un producto: lo que diga su unidad de medida; si la empresa no la tiene, solo enteros. */
    private BigDecimal pasoDeLaUnidad(String unidad) {
        return unidad == null || unidad.isBlank() ? BigDecimal.ONE
                : products.sellStepOfUnit(tenant.getCompanyId(), unidad).orElse(BigDecimal.ONE);
    }

    private static Integer dias(Integer valor, String campo) {
        if (valor == null) return null;
        if (valor < 0 || valor > 3650) {
            throw new IllegalStateException("Los días de «" + campo + "» van de 0 a 3650.");
        }
        return valor;
    }

    /**
     * La descripción que queda: la pedida sin espacios sobrantes, la actual si
     * no vino (una pantalla o integración que no conoce el campo no la borra) y
     * ninguna si vino vacía.
     */
    static String descripcion(String actual, String pedida) {
        if (pedida == null) return actual;
        String limpia = pedida.strip();
        return limpia.isEmpty() ? null : limpia;
    }

    /**
     * La categoría y todas las que cuelgan de ella, de las de la empresa. Vacía
     * si la categoría no es de esta empresa. Tolera ciclos (no deberían existir).
     */
    static List<Long> conSubcategorias(List<Category> todas, Long raiz) {
        if (todas.stream().noneMatch(c -> raiz.equals(c.getId()))) return List.of();
        List<Long> out = new java.util.ArrayList<>(List.of(raiz));
        for (int i = 0; i < out.size(); i++) {
            Long padre = out.get(i);
            for (Category c : todas) {
                if (padre.equals(c.getParentId()) && !out.contains(c.getId())) out.add(c.getId());
            }
        }
        return out;
    }

    /** Medida opcional: vacía es "sin medida"; cero o negativa no tiene sentido. */
    private static BigDecimal medida(BigDecimal valor, String nombre) {
        if (valor == null) return null;
        if (valor.signum() <= 0) throw new IllegalStateException("El " + nombre + " debe ser mayor que cero");
        return valor;
    }

    private void syncSupplier(Product product, ProductRequest req, boolean creating) {
        boolean rawMaterial = "raw_material".equalsIgnoreCase(product.getItemType());
        boolean hasSupplierData = req.supplierId() != null || req.supplierCost() != null;
        if (!rawMaterial && !hasSupplierData) {
            return;
        }
        if (req.supplierId() == null || req.supplierCost() == null || req.supplierCost().signum() <= 0) {
            if (creating || hasSupplierData) {
                throw new IllegalStateException("Una materia prima requiere proveedor y costo para ese proveedor");
            }
            return;
        }
        Long companyId = tenant.getCompanyId();
        Supplier supplier = suppliers.findByIdAndCompanyId(req.supplierId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor " + req.supplierId() + " no encontrado"));
        List<ProductSupplier> existing = productSuppliers
                .findByCompanyIdAndProductIdOrderByPreferredDesc(companyId, product.getId());
        ProductSupplier relation = productSuppliers
                .findByCompanyIdAndProductIdAndSupplierId(companyId, product.getId(), supplier.getId())
                .orElseGet(ProductSupplier::new);
        boolean newRelation = relation.getId() == null;
        BigDecimal costoAnterior = newRelation ? null : relation.getUnitCost();
        relation.setCompanyId(companyId);
        relation.setProductId(product.getId());
        relation.setSupplierId(supplier.getId());
        relation.setUnitCost(req.supplierCost());
        if (newRelation) {
            relation.setPreferred(existing.isEmpty());
        }
        productSuppliers.save(relation);
        registrarPrecio(relation, costoAnterior);
        if (rawMaterial) {
            product.setCost(req.supplierCost());
        }
    }

    private void ensureSkuAvailable(String sku, Long productId) {
        products.findBySkuAndCompanyId(sku, tenant.getCompanyId())
                .filter(existing -> productId == null || !existing.getId().equals(productId))
                .ifPresent(existing -> {
                    throw new IllegalStateException("El SKU " + sku + " ya está registrado para otro producto");
                });
        saleUnits.ensureNotBarcode(sku, productId);
    }

    /** Lo que se acaba de guardar: se puede buscar por lo nuevo y se devuelve como quedó. */
    private ProductResponse guardado(Product p) {
        search.refresh(p.getId());
        return toResponse(p);
    }

    private Page<ProductResponse> pagina(Page<Product> page) {
        return Page.of(toResponses(page.getContent()), page.getPageable(), page.getTotalSize());
    }

    /** Después de las unidades: el precio por volumen de una caja nueva necesita que ya exista. */
    private void syncVolumen(Product p, ProductRequest req) {
        if (req.volumePrices() == null && req.saleUnits() == null) return;
        volumePrices.sync(p, saleUnits.of(List.of(p.getId())).getOrDefault(p.getId(), List.of()), req.volumePrices(), req.saleUnits());
    }

    private ProductResponse toResponse(Product p) {
        return toResponses(List.of(p)).get(0);
    }

    /** Proveedores, códigos y existencias de todos se leen juntos: uno por uno eran tres consultas más por producto. */
    private List<ProductResponse> toResponses(Collection<Product> lista) {
        if (lista.isEmpty()) return List.of();
        Long companyId = tenant.getCompanyId();
        List<Long> ids = lista.stream().map(Product::getId).toList();
        List<ProductSupplier> relaciones = productSuppliers.findByCompanyIdAndProductIdInOrderByPreferredDesc(companyId, ids);
        Map<Long, String> proveedores = relaciones.isEmpty() ? Map.of() : suppliers.findByCompanyIdAndIdIn(companyId,
                        relaciones.stream().map(ProductSupplier::getSupplierId).distinct().toList()).stream()
                .collect(Collectors.toMap(Supplier::getId, Supplier::getName));
        Map<Long, List<ProductResponse.SupplierCostResponse>> costos = relaciones.stream()
                .collect(Collectors.groupingBy(ProductSupplier::getProductId, Collectors.mapping(
                        x -> new ProductResponse.SupplierCostResponse(x.getSupplierId(), proveedores.get(x.getSupplierId()),
                                x.getUnitCost(), x.getPreferred()), Collectors.toList())));
        Map<Long, List<ProductBarcode>> codigos = barcodes.findByCompanyIdAndProductIdInOrderById(companyId, ids).stream()
                .collect(Collectors.groupingBy(ProductBarcode::getProductId));
        Map<Long, List<ProductSaleUnit>> unidades = saleUnits.of(ids);
        Map<Long, List<ProductPrice>> volumen = volumePrices.of(ids);
        Map<Long, BigDecimal> hay = stockService.totals(ids);
        List<ProductResponse> out = new ArrayList<>(lista.size());
        for (Product p : lista) {
            out.add(toResponse(p, costos.getOrDefault(p.getId(), List.of()), codigos.getOrDefault(p.getId(), List.of()),
                    unidades.getOrDefault(p.getId(), List.of()), volumen.getOrDefault(p.getId(), List.of()),
                    hay.getOrDefault(p.getId(), BigDecimal.ZERO)));
        }
        return out;
    }

    private static ProductResponse toResponse(Product p, List<ProductResponse.SupplierCostResponse> supplierCosts,
                                              List<ProductBarcode> codigos, List<ProductSaleUnit> unidades,
                                              List<ProductPrice> volumen, BigDecimal hay) {
        Category c = p.getCategory();
        return new ProductResponse(
                p.getId(), p.getSku(), p.getName(),
                c != null ? c.getId() : null,
                c != null ? c.getName() : null,
                p.getPrice(), p.getCost(), p.getAvgCost(),
                p.getUnit(), p.getPurchaseUnit(), p.getPurchaseFactor(),
                p.getItemType(), p.getTracksStock(), p.getMinStock(), p.getStatus(), supplierCosts,
                p.getHeight(), p.getWidth(), p.getDepth(), p.getDimensionUnit(),
                p.getOrigin(), p.getReviewStatus(), p.getReviewNotes(), p.getCreatedAt(),
                p.getImageUpdatedAt() != null ? p.getImageUpdatedAt().toEpochMilli() : null,
                p.getDescription(),
                p.getLotControl() != null ? p.getLotControl() : "none",
                p.getExpiryCriticalDays(), p.getExpiryWarningDays(),
                p.isVaccine(),
                p.getBrand(), codigosDe(codigos, null), p.getSellStep(), hay,
                unidades.stream().map(u -> new ProductResponse.SaleUnit(u.getId(), u.getName(), u.getFactor(), u.getPrice(),
                        u.getSellStep(), u.isPreferred(), u.isActive(), codigosDe(codigos, u.getId()), volumenDe(volumen, u.getId()))).toList(),
                volumenDe(volumen, null)
        );
    }

    private static List<ProductRequest.VolumePrice> volumenDe(List<ProductPrice> precios, Long unidad) {
        return precios.stream().filter(x -> Objects.equals(x.getSaleUnitId(), unidad))
                .map(x -> new ProductRequest.VolumePrice(x.getMinQuantity(), x.getPrice())).toList();
    }

    private static List<String> codigosDe(List<ProductBarcode> codigos, Long unidad) {
        return codigos.stream().filter(b -> Objects.equals(b.getSaleUnitId(), unidad)).map(ProductBarcode::getCode).toList();
    }

    private Category resolveCategory(Long categoryId) {
        if (categoryId == null) {
            return null;
        }
        return categories.findByIdAndCompanyId(categoryId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Categoría " + categoryId + " no encontrada"));
    }

    private Product find(Long id) {
        return products.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + id + " no encontrado"));
    }

}
