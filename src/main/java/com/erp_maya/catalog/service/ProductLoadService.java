package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.domain.ProductLoad;
import com.erp_maya.catalog.dto.ProductLoadDtos;
import com.erp_maya.catalog.repository.CategoryRepository;
import com.erp_maya.catalog.repository.ProductLoadRepository;
import com.erp_maya.catalog.service.ProductLoadRules.Catalog;
import com.erp_maya.catalog.service.ProductLoadRules.Decision;
import com.erp_maya.catalog.service.ProductLoadRules.Existing;
import com.erp_maya.catalog.service.ProductLoadRules.SaveCode;
import com.erp_maya.catalog.service.ProductLoadRules.SaveUnit;
import com.erp_maya.catalog.service.ProductLoadRules.UnitNow;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.inventory.service.InventoryPostingService;
import com.erp_maya.inventory.service.OpeningStock;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.uom.repository.UnitOfMeasureRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Carga del catálogo desde un archivo: hasta 20,000 filas que se revisan de una vez
 * y se guardan por bloques.
 *
 * <p>Cada bloque es una transacción y marca sus filas; si algo se corta, se vuelve a
 * llamar y sigue desde ahí. La existencia inicial entra al final, toda junta y con su
 * partida: a medias no queda ninguna existencia sin contabilizar.
 *
 * <p>Escribe con consultas de miles de filas y no producto por producto como
 * {@link ProductService}. Las reglas son las mismas y están en {@link ProductLoadRules}.
 */
@Singleton
public class ProductLoadService {

    /** El origen de su partida y de sus movimientos en el kárdex. */
    public static final String SOURCE = "product_load";

    private static final int MAX_FILAS = 20_000;
    private static final int BLOQUE = 1_000;
    private static final int MAX_PAGINA = MAX_FILAS;
    /** Lo que se nombra de una lista («se crearán estas categorías»); las demás solo se cuentan al verlas en la tabla. */
    private static final int MAX_NOMBRES = 200;

    private final ProductLoadRepository loads;
    private final CategoryRepository categories;
    private final UnitOfMeasureRepository units;
    private final BranchRepository branches;
    private final UserRepository users;
    private final ProductSearch search;
    private final StockService stock;
    private final OpeningStock openings;
    private final InventoryPostingService accounting;
    private final EntityManager em;
    private final ObjectMapper json;
    private final TenantContext tenant;

    public ProductLoadService(ProductLoadRepository loads, CategoryRepository categories, UnitOfMeasureRepository units,
                              BranchRepository branches, UserRepository users, ProductSearch search, StockService stock,
                              OpeningStock openings, InventoryPostingService accounting, EntityManager em, ObjectMapper json,
                              TenantContext tenant) {
        this.loads = loads;
        this.categories = categories;
        this.units = units;
        this.branches = branches;
        this.users = users;
        this.search = search;
        this.stock = stock;
        this.openings = openings;
        this.accounting = accounting;
        this.em = em;
        this.json = json;
        this.tenant = tenant;
    }

    // ── Consultas ────────────────────────────────────────────────────────

    @Transactional
    public List<ProductLoadDtos.Load> list() {
        return resumen(loads.findTop10ByCompanyIdOrderByIdDesc(tenant.getCompanyId()));
    }

    @Transactional
    public ProductLoadDtos.Load get(Long id) {
        return resumen(List.of(buscar(id))).get(0);
    }

    @Transactional
    public Page<ProductLoadDtos.Row> rows(Long id, @Nullable String kind, int page, int size) {
        buscar(id);
        String donde = "load_id = :carga" + switch (kind == null ? "" : kind) {
            case "" -> "";
            case ProductLoadRules.CREATE, ProductLoadRules.UPDATE, ProductLoadRules.SAME, ProductLoadRules.ERROR -> " AND action = '" + kind + "'";
            case "note" -> " AND note IS NOT NULL";
            default -> throw new IllegalStateException("Filtro no válido: " + kind);
        };
        int cuantas = Math.clamp(size, 1, MAX_PAGINA);
        int desde = Math.max(page, 0);
        List<ProductLoadDtos.Row> filas = filas(em.createNativeQuery("SELECT row_number, action, product_id, message, note, opening_quantity, "
                        + "CAST(cells AS TEXT) FROM product_load_rows WHERE " + donde + " ORDER BY row_number LIMIT " + cuantas
                        + " OFFSET " + (long) desde * cuantas).setParameter("carga", id)).stream()
                .map(r -> new ProductLoadDtos.Row(((Number) r[0]).intValue(), (String) r[1], id(r[2]), (String) r[3], (String) r[4],
                        (BigDecimal) r[5], celdas((String) r[6]))).toList();
        long total = ((Number) em.createNativeQuery("SELECT count(*) FROM product_load_rows WHERE " + donde).setParameter("carga", id)
                .getSingleResult()).longValue();
        return Page.of(filas, Pageable.from(desde, cuantas), total);
    }

    private ProductLoad buscar(Long id) {
        return loads.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Carga " + id + " no encontrada"));
    }

    private List<ProductLoadDtos.Load> resumen(List<ProductLoad> cargas) {
        if (cargas.isEmpty()) return List.of();
        em.flush();
        Long companyId = tenant.getCompanyId();
        Map<Long, Object[]> cuentas = filas(em.createNativeQuery("""
                SELECT load_id, count(*), count(*) FILTER (WHERE action = 'create'), count(*) FILTER (WHERE action = 'update'),
                       count(*) FILTER (WHERE action = 'same'), count(*) FILTER (WHERE action = 'error'),
                       count(*) FILTER (WHERE note IS NOT NULL), count(*) FILTER (WHERE saved_at IS NOT NULL),
                       count(*) FILTER (WHERE opening_quantity > 0), count(*) FILTER (WHERE stock_skipped)
                  FROM product_load_rows WHERE load_id IN (:cargas) GROUP BY load_id
                """).setParameter("cargas", cargas.stream().map(ProductLoad::getId).toList())).stream()
                .collect(Collectors.toMap(r -> id(r[0]), Function.identity()));
        Map<Long, String> sucursales = branches.findByCompanyId(companyId).stream().collect(Collectors.toMap(Branch::getId, Branch::getName));
        Map<Long, String> nombres = users.findByCompanyIdAndIdIn(companyId, cargas.stream().map(ProductLoad::getUserId).filter(Objects::nonNull)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(User::getId, User::getName));
        return cargas.stream().map(l -> {
            Object[] r = cuentas.getOrDefault(l.getId(), new Object[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
            int[] n = new int[r.length];
            for (int i = 1; i < r.length; i++) n[i] = ((Number) r[i]).intValue();
            return new ProductLoadDtos.Load(l.getId(), l.getFileName(), l.getBranchId(), sucursales.get(l.getBranchId()),
                    nombres.get(l.getUserId()), l.getStatus(), l.getCreatedAt(), l.getFinishedAt(), n[1], n[2], n[3], n[4], n[5], n[6],
                    n[7], n[8], l.getOpeningValue(), n[9], l.getNewCategories(), l.getNewUnits());
        }).toList();
    }

    // ── Revisar ──────────────────────────────────────────────────────────

    /** Deja anotado qué se haría con cada fila. La revisión anterior de esa persona, si no la guardó, se descarta. */
    @Transactional
    public ProductLoadDtos.Load review(ProductLoadDtos.Request req, @Nullable Long userId) {
        Long companyId = tenant.getCompanyId();
        Branch sucursal = sucursal(req.branchId());
        if (req.rows().size() > MAX_FILAS) {
            throw new IllegalStateException("El archivo trae " + req.rows().size() + " productos y se cargan hasta " + MAX_FILAS
                    + " a la vez. Divídelo en varios.");
        }
        if (req.rows().stream().map(ProductLoadDtos.RowRequest::row).distinct().count() < req.rows().size()) {
            throw new IllegalStateException("El archivo llegó con filas repetidas: vuelve a subirlo");
        }
        em.createNativeQuery("DELETE FROM product_loads WHERE company_id = :empresa AND status = 'review' "
                        + "AND user_id IS NOT DISTINCT FROM CAST(:usuario AS BIGINT)")
                .setParameter("empresa", companyId).setParameter("usuario", userId == null ? null : userId.toString()).executeUpdate();

        Catalog catalogo = catalogo(sucursal);
        Map<String, Integer> archivo = new HashMap<>();
        Set<String> categorias = new HashSet<>();
        List<String> nuevas = new ArrayList<>();
        Map<String, String> raras = new LinkedHashMap<>();
        BigDecimal valor = BigDecimal.ZERO;
        List<Map<String, Object>> filas = new ArrayList<>();
        for (ProductLoadDtos.RowRequest r : req.rows().stream().sorted(Comparator.comparing(ProductLoadDtos.RowRequest::row)).toList()) {
            Map<String, String> celdas = llenas(req.fields(), r.values());
            Decision d = ProductLoadRules.decide(r.row(), celdas, catalogo, archivo);
            if (d.newCategory() != null && categorias.add(ProductService.normalizar(d.newCategory()))) nuevas.add(d.newCategory());
            if (d.newUnit() != null) raras.putIfAbsent(d.newUnit().toLowerCase(Locale.ROOT), d.newUnit());
            valor = valor.add(d.openingValue());
            Map<String, Object> fila = resultado(r.row(), d);
            fila.put("cells", celdas);
            filas.add(fila);
        }

        ProductLoad load = new ProductLoad();
        load.setCompanyId(companyId);
        load.setBranchId(sucursal.getId());
        load.setUserId(userId);
        load.setFileName(req.fileName().strip());
        load.setNewCategories(nuevas.stream().limit(MAX_NOMBRES).toList());
        load.setNewUnits(raras.values().stream().limit(MAX_NOMBRES).toList());
        load.setOpeningValue(valor.setScale(2, RoundingMode.HALF_UP));
        loads.save(load);
        em.flush();
        for (int i = 0; i < filas.size(); i += BLOQUE) {
            em.createNativeQuery("""
                    INSERT INTO product_load_rows (company_id, load_id, row_number, cells, action, product_id, message, note, opening_quantity, stock_skipped)
                    SELECT :empresa, :carga, x.fila, x.cells, x.action, x.product, x.message, x.note, x.opening, x.skipped
                      FROM jsonb_to_recordset(CAST(:filas AS JSONB)) AS x(fila INT, cells JSONB, action TEXT, product BIGINT, message TEXT,
                           note TEXT, opening NUMERIC, skipped BOOLEAN)
                    """).setParameter("empresa", companyId).setParameter("carga", load.getId())
                    .setParameter("filas", escribir(filas.subList(i, Math.min(i + BLOQUE, filas.size())))).executeUpdate();
        }
        return resumen(List.of(load)).get(0);
    }

    @Transactional
    public void discard(Long id) {
        ProductLoad load = apartar(id);
        if (!ProductLoad.REVIEW.equals(load.getStatus())) {
            throw new IllegalStateException("Esta carga ya empezó a guardarse: no se puede descartar");
        }
        loads.delete(load);   // la base borra sus filas
    }

    // ── Guardar ──────────────────────────────────────────────────────────

    /** Guarda el siguiente bloque de filas y, con el último, la existencia inicial. Repetirla ya terminada no hace nada. */
    @Transactional
    public ProductLoadDtos.Load save(Long id, @Nullable Long userId) {
        ProductLoad load = apartar(id);
        if (!ProductLoad.DONE.equals(load.getStatus())) {
            Branch sucursal = sucursal(load.getBranchId());
            if (ProductLoad.REVIEW.equals(load.getStatus())) {
                if (load.getOpeningValue().signum() > 0) accounting.checkOpening();
                load.setStatus(ProductLoad.SAVING);
            }
            if (guardarBloque(load, sucursal) < BLOQUE) terminar(load, sucursal, userId);
            loads.update(load);
        }
        return resumen(List.of(load)).get(0);
    }

    private ProductLoad apartar(Long id) {
        loads.lockFor(id, tenant.getCompanyId());
        return buscar(id);
    }

    private Branch sucursal(Long id) {
        return branches.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Sucursal " + id + " no encontrada"));
    }

    /**
     * Vuelve a decidir cada fila con lo que hay en este momento: entre la revisión y
     * guardar, alguien pudo crear ese producto o usar ese código de barras.
     *
     * @return cuántas filas tomó
     */
    private int guardarBloque(ProductLoad load, Branch sucursal) {
        List<Object[]> pendientes = filas(em.createNativeQuery("SELECT row_number, CAST(cells AS TEXT) FROM product_load_rows "
                + "WHERE load_id = :carga AND action IN ('create', 'update') AND saved_at IS NULL ORDER BY row_number LIMIT " + BLOQUE)
                .setParameter("carga", load.getId()));
        if (pendientes.isEmpty()) return 0;
        Catalog catalogo = catalogo(sucursal);
        Map<Integer, Decision> decisiones = new LinkedHashMap<>();
        for (Object[] r : pendientes) {
            int fila = ((Number) r[0]).intValue();
            decisiones.put(fila, ProductLoadRules.decide(fila, celdas((String) r[1]), catalogo, null));
        }
        List<Decision> guardar = decisiones.values().stream().filter(d -> d.save() != null).toList();
        crearCategorias(guardar, catalogo);
        Map<String, Long> ids = guardarProductos(guardar, catalogo);
        guardarUnidades(guardar, ids);
        search.refresh(guardar.stream().map(d -> producto(d, ids)).toList());
        marcar(load, decisiones, ids);
        return pendientes.size();
    }

    private void crearCategorias(List<Decision> decisiones, Catalog catalogo) {
        for (Decision d : decisiones) {
            String nombre = d.save().category();
            if (nombre == null || catalogo.categoryId(nombre) != null) continue;
            Category c = new Category();
            c.setCompanyId(tenant.getCompanyId());
            c.setName(nombre);
            catalogo.addCategory(categories.save(c).getId(), nombre);
        }
        em.flush();
    }

    private static final String COLUMNAS = "AS x(id BIGINT, sku TEXT, name TEXT, brand TEXT, category BIGINT, unit TEXT, "
            + "price NUMERIC, cost NUMERIC, minstock NUMERIC, sellstep NUMERIC)";

    /** @return el id de cada producto nuevo por su código */
    private Map<String, Long> guardarProductos(List<Decision> decisiones, Catalog catalogo) {
        // Sus filas se apartan en el orden de siempre: una venta a la vez no se queda esperando a la carga ni al revés.
        stock.lock(decisiones.stream().map(Decision::productId).filter(Objects::nonNull).toList());
        List<Map<String, Object>> productos = new ArrayList<>();
        for (Decision d : decisiones) {
            ProductLoadRules.Save s = d.save();
            Map<String, Object> p = new HashMap<>();
            p.put("id", d.productId());
            p.put("sku", s.sku());
            p.put("name", s.name());
            p.put("brand", s.brand());
            p.put("category", catalogo.categoryId(s.category()));
            p.put("unit", s.unit());
            p.put("price", s.price());
            p.put("cost", s.cost());
            p.put("minstock", s.minStock());
            p.put("sellstep", s.sellStep());
            productos.add(p);
        }
        String filas = escribir(productos);
        em.createNativeQuery("""
                UPDATE products p
                   SET name = coalesce(x.name, p.name), brand = coalesce(x.brand, p.brand), category_id = coalesce(x.category, p.category_id),
                       unit = coalesce(x.unit, p.unit), price = coalesce(x.price, p.price), cost = coalesce(x.cost, p.cost),
                       min_stock = coalesce(x.minstock, p.min_stock), sell_step = coalesce(x.sellstep, p.sell_step), updated_at = now()
                  FROM jsonb_to_recordset(CAST(:filas AS JSONB))\s""" + COLUMNAS + " WHERE x.id = p.id AND p.company_id = :empresa")
                .setParameter("filas", filas).setParameter("empresa", tenant.getCompanyId()).executeUpdate();
        // Lo que no va aquí nace con el valor de su columna: vendible, activo, con existencias y sin lotes.
        em.createNativeQuery("""
                INSERT INTO products (company_id, sku, name, brand, category_id, unit, price, cost, min_stock, sell_step)
                SELECT :empresa, x.sku, x.name, x.brand, x.category, x.unit, x.price, x.cost, x.minstock, x.sellstep
                  FROM jsonb_to_recordset(CAST(:filas AS JSONB))\s""" + COLUMNAS + " WHERE x.id IS NULL")
                .setParameter("filas", filas).setParameter("empresa", tenant.getCompanyId()).executeUpdate();

        List<String> nuevos = decisiones.stream().filter(d -> d.productId() == null).map(d -> d.save().sku()).toList();
        if (nuevos.isEmpty()) return Map.of();
        return filas(em.createNativeQuery("SELECT p.id, p.sku FROM products p JOIN jsonb_array_elements_text(CAST(:codigos AS JSONB)) x ON x = p.sku "
                        + "WHERE p.company_id = :empresa")
                .setParameter("codigos", escribir(nuevos)).setParameter("empresa", tenant.getCompanyId())).stream()
                .collect(Collectors.toMap(r -> (String) r[1], r -> id(r[0])));
    }

    private void guardarUnidades(List<Decision> decisiones, Map<String, Long> ids) {
        List<Map<String, Object>> unidades = new ArrayList<>();
        List<Map<String, Object>> codigos = new ArrayList<>();
        for (Decision d : decisiones) {
            Long producto = producto(d, ids);
            for (SaveUnit u : d.save().units()) {
                Map<String, Object> x = new HashMap<>();
                x.put("product", producto);
                x.put("name", u.name());
                x.put("factor", u.factor());
                x.put("price", u.price());
                x.put("sellstep", u.sellStep());
                unidades.add(x);
            }
            for (SaveCode c : d.save().codes()) {
                Map<String, Object> x = new HashMap<>();
                x.put("product", producto);
                x.put("unit", c.unit());
                x.put("code", c.code());
                codigos.add(x);
            }
        }
        if (!unidades.isEmpty()) {
            em.createNativeQuery("""
                    INSERT INTO product_sale_units (company_id, product_id, name, factor, price, sell_step)
                    SELECT :empresa, x.product, x.name, x.factor, x.price, x.sellstep
                      FROM jsonb_to_recordset(CAST(:filas AS JSONB)) AS x(product BIGINT, name TEXT, factor NUMERIC, price NUMERIC, sellstep NUMERIC)
                    ON CONFLICT (product_id, lower(name)) DO UPDATE SET factor = EXCLUDED.factor, price = EXCLUDED.price, active = TRUE
                    """).setParameter("empresa", tenant.getCompanyId()).setParameter("filas", escribir(unidades)).executeUpdate();
        }
        if (!codigos.isEmpty()) {
            em.createNativeQuery("""
                    INSERT INTO product_barcodes (company_id, product_id, sale_unit_id, code)
                    SELECT :empresa, x.product, u.id, x.code
                      FROM jsonb_to_recordset(CAST(:filas AS JSONB)) AS x(product BIGINT, unit TEXT, code TEXT)
                      LEFT JOIN product_sale_units u ON u.product_id = x.product AND lower(u.name) = lower(x.unit)
                    ON CONFLICT (company_id, upper(code)) DO UPDATE SET sale_unit_id = EXCLUDED.sale_unit_id
                     WHERE product_barcodes.product_id = EXCLUDED.product_id
                    """).setParameter("empresa", tenant.getCompanyId()).setParameter("filas", escribir(codigos)).executeUpdate();
        }
    }

    private void marcar(ProductLoad load, Map<Integer, Decision> decisiones, Map<String, Long> ids) {
        List<Map<String, Object>> filas = new ArrayList<>();
        decisiones.forEach((fila, d) -> {
            Map<String, Object> r = resultado(fila, d);
            if (d.save() != null) r.put("product", producto(d, ids));
            filas.add(r);
        });
        em.createNativeQuery("""
                UPDATE product_load_rows r
                   SET action = x.action, product_id = x.product, message = x.message, note = x.note, opening_quantity = x.opening,
                       stock_skipped = x.skipped, saved_at = CASE WHEN x.action = 'error' THEN NULL ELSE now() END
                  FROM jsonb_to_recordset(CAST(:filas AS JSONB)) AS x(fila INT, action TEXT, product BIGINT, message TEXT, note TEXT,
                       opening NUMERIC, skipped BOOLEAN)
                 WHERE r.load_id = :carga AND r.row_number = x.fila
                """).setParameter("filas", escribir(filas)).setParameter("carga", load.getId()).executeUpdate();
    }

    /** La existencia inicial de toda la carga, en una sola partida. */
    private void terminar(ProductLoad load, Branch sucursal, @Nullable Long userId) {
        Map<Long, BigDecimal> cantidades = new HashMap<>();
        for (Object[] r : filas(em.createNativeQuery("SELECT product_id, opening_quantity FROM product_load_rows "
                + "WHERE load_id = :carga AND opening_quantity > 0 AND saved_at IS NOT NULL AND product_id IS NOT NULL")
                .setParameter("carga", load.getId()))) {
            cantidades.put(id(r[0]), (BigDecimal) r[1]);
        }
        String referencia = "Carga " + load.getId();
        OpeningStock.Result entrada = openings.enter(sucursal.getId(), userId, SOURCE, referencia, cantidades);
        accounting.opening(SOURCE, load.getId(), "Existencia inicial de " + entrada.productIds().size() + " productos en "
                + sucursal.getName() + " · " + referencia, referencia, entrada.value());
        // Los que se vendieron, se contaron o se compraron mientras se cargaba.
        List<Long> seMovieron = cantidades.keySet().stream().filter(p -> !entrada.productIds().contains(p)).toList();
        if (!seMovieron.isEmpty()) {
            em.createNativeQuery("UPDATE product_load_rows SET opening_quantity = NULL, stock_skipped = TRUE, note = :nota "
                            + "WHERE load_id = :carga AND product_id IN (:productos)")
                    .setParameter("nota", "Se movió mientras se cargaba: su existencia inicial no entró")
                    .setParameter("carga", load.getId()).setParameter("productos", seMovieron).executeUpdate();
        }
        load.setOpeningValue(entrada.value());
        load.setStatus(ProductLoad.DONE);
        load.setFinishedAt(Instant.now());
    }

    private static Long producto(Decision d, Map<String, Long> ids) {
        return d.productId() != null ? d.productId() : ids.get(d.save().sku());
    }

    // ── Lo que hay en la empresa ─────────────────────────────────────────

    private Catalog catalogo(Branch sucursal) {
        Long companyId = tenant.getCompanyId();
        Catalog out = new Catalog(sucursal.getName());
        categories.findByCompanyId(companyId).stream().sorted(Comparator.comparing(Category::getId))
                .forEach(c -> out.addCategory(c.getId(), c.getName()));
        units.findByCompanyId(companyId).stream().filter(u -> Boolean.TRUE.equals(u.getActive())).sorted(Comparator.comparing(u -> u.getId()))
                .forEach(u -> out.addUnit(u.getCode(), u.getName(), u.getSymbol(), u.getSellStep()));

        Map<Long, List<UnitNow>> unidades = new HashMap<>();
        for (Object[] r : deEmpresa("SELECT product_id, id, name, factor, price, sell_step FROM product_sale_units "
                + "WHERE company_id = :empresa AND active ORDER BY id")) {
            unidades.computeIfAbsent(id(r[0]), k -> new ArrayList<>())
                    .add(new UnitNow(id(r[1]), (String) r[2], (BigDecimal) r[3], (BigDecimal) r[4], (BigDecimal) r[5]));
        }
        Map<Long, Map<String, Long>> codigos = new HashMap<>();
        for (Object[] r : deEmpresa("SELECT product_id, upper(code), sale_unit_id FROM product_barcodes WHERE company_id = :empresa")) {
            codigos.computeIfAbsent(id(r[0]), k -> new HashMap<>()).put((String) r[1], id(r[2]));
        }
        Set<Long> movidos = new HashSet<>();
        List<?> conMovimientos = em.createNativeQuery("SELECT DISTINCT product_id FROM stock_movements WHERE company_id = :empresa AND branch_id = :sucursal "
                        + "UNION SELECT product_id FROM product_stock WHERE company_id = :empresa AND branch_id = :sucursal AND quantity <> 0")
                .setParameter("empresa", companyId).setParameter("sucursal", sucursal.getId()).getResultList();
        conMovimientos.forEach(r -> movidos.add(((Number) r).longValue()));

        for (Object[] r : deEmpresa("SELECT id, sku, name, brand, category_id, unit, price, cost, avg_cost, min_stock, sell_step, "
                + "upper(coalesce(status, '')) <> 'INACTIVE', coalesce(tracks_stock, TRUE), lot_control <> 'none', review_status "
                + "FROM products WHERE company_id = :empresa ORDER BY id")) {
            Long id = id(r[0]);
            out.add(new Existing(id, (String) r[1], (String) r[2], (String) r[3], id(r[4]), (String) r[5], (BigDecimal) r[6], (BigDecimal) r[7],
                    (BigDecimal) r[8], (BigDecimal) r[9], (BigDecimal) r[10], (Boolean) r[11], (Boolean) r[12], (Boolean) r[13], (String) r[14],
                    movidos.contains(id), unidades.getOrDefault(id, List.of()), codigos.getOrDefault(id, Map.of())));
        }
        return out;
    }

    private List<Object[]> deEmpresa(String sql) {
        return filas(em.createNativeQuery(sql).setParameter("empresa", tenant.getCompanyId()));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static Map<String, Object> resultado(int fila, Decision d) {
        Map<String, Object> r = new HashMap<>();
        r.put("fila", fila);
        r.put("action", d.action());
        r.put("product", d.productId());
        r.put("message", d.message());
        r.put("note", d.note());
        r.put("opening", d.opening());
        r.put("skipped", d.stockSkipped());
        return r;
    }

    /** Solo las celdas llenas, por campo. El carácter nulo no se puede guardar en la base. */
    private static Map<String, String> llenas(List<String> campos, List<String> valores) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(campos.size(), valores.size()); i++) {
            String v = valores.get(i);
            if (v != null && !v.isBlank()) out.put(campos.get(i), v.replace("\u0000", ""));
        }
        return out;
    }

    private static @Nullable Long id(@Nullable Object v) {
        return v == null ? null : ((Number) v).longValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> filas(Query q) {
        return q.getResultList();
    }

    private String escribir(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Map<String, String> celdas(String s) {
        try {
            return json.readValue(s, Argument.mapOf(String.class, String.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
