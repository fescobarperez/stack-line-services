package com.erp_maya.catalog.service;

import com.erp_maya.catalog.dto.ProductSummary;
import com.erp_maya.common.TenantContext;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * El único buscador de productos. Cada producto guarda en {@code search_text}
 * todo por lo que se le puede buscar (migración 144) y buscar es que ahí estén
 * todas las palabras, en cualquier orden.
 *
 * <p>Quien cambie algo de un producto que entre en ese texto —su ficha, sus
 * códigos de barras, el nombre de su categoría, su código de proveedor— llama
 * aquí a {@code refresh}. El texto no se mapea en la entidad: nadie más lo escribe.
 */
@Singleton
public class ProductSearch {

    /** Lo que se escribe en un buscador no pasa de aquí; más largo no es una búsqueda. */
    private static final int MAX_TEXTO = 120;

    /** Lo que hay de un producto en todas las sucursales, ubicaciones y lotes. */
    private static final String EXISTENCIA =
            "(SELECT coalesce(sum(e.quantity), 0) FROM product_stock e WHERE e.product_id = p.id)";

    /** Por qué se puede ordenar una lista, y la columna de cada cosa. */
    private static final Map<String, String> ORDENES = Map.ofEntries(
            Map.entry("sku", "lower(p.sku)"),
            Map.entry("name", "lower(p.name)"),
            Map.entry("category", "(SELECT lower(c.name) FROM categories c WHERE c.id = p.category_id)"),
            Map.entry("itemType", "p.item_type"),
            Map.entry("cost", "p.cost"),
            Map.entry("price", "p.price"),
            // Sin precio no hay margen: va al final.
            Map.entry("margin", "CASE WHEN p.price > 0 THEN (p.price - coalesce(p.cost, 0)) / p.price END"),
            Map.entry("stock", EXISTENCIA),
            Map.entry("minStock", "p.min_stock"),
            Map.entry("lotControl", "p.lot_control"),
            Map.entry("unit", "lower(p.unit)"),
            Map.entry("purchaseUnit", "lower(nullif(p.purchase_unit, ''))"));

    /**
     * Qué se busca. Sin {@code text} ni orden vienen primero los más vendidos en los
     * últimos 30 días ({@code branchId} nulo = en toda la empresa).
     *
     * @param stock {@code ok}, {@code low} (bajo su mínimo) o {@code out} (agotado); nulo = todos
     */
    public record Filter(@Nullable String text, @Nullable String itemType, @Nullable Collection<Long> categoryIds,
                         boolean activeOnly, @Nullable Long branchId, @Nullable String stock) {}

    /** @param by una de las claves de {@link #ORDENES} */
    public record Order(String by, boolean desc) {}

    /** @param exact los que tienen justo ese código de barras o ese SKU */
    public record Found(List<Long> ids, Set<Long> exact, long total) {}

    private final EntityManager em;
    private final TenantContext tenant;

    public ProductSearch(EntityManager em, TenantContext tenant) {
        this.em = em;
        this.tenant = tenant;
    }

    @Transactional
    public Found find(Filter f, int page, int size) {
        return find(f, null, page, size);
    }

    @Transactional
    public Found find(Filter f, @Nullable Order orden, int page, int size) {
        Map<String, Object> valores = new LinkedHashMap<>();
        valores.put("empresa", tenant.getCompanyId());
        String donde = filtros(f, valores);
        String texto = texto(f);
        String sql = orden != null ? ordenados(orden, texto, donde, valores)
                : texto.isEmpty() ? masVendidos(f, donde, valores) : porTexto(texto, donde, valores);

        List<Object[]> filas = filas(sql + " LIMIT " + size + " OFFSET " + (long) page * size, valores);
        List<Long> ids = new ArrayList<>();
        Set<Long> exactos = new HashSet<>();
        for (Object[] r : filas) {
            Long id = ((Number) r[0]).longValue();
            ids.add(id);
            if (Boolean.TRUE.equals(r[1])) exactos.add(id);
        }
        // El total viene en cada fila; una página más allá del final no trae ninguna.
        long total = !filas.isEmpty() ? ((Number) filas.get(0)[2]).longValue()
                : page == 0 ? 0 : find(f, orden, 0, 1).total();
        return new Found(ids, exactos, total);
    }

    /** Cuántos productos cumplen el filtro y cuánto valen sus existencias. */
    @Transactional
    public ProductSummary summary(Filter f) {
        Map<String, Object> valores = new LinkedHashMap<>();
        valores.put("empresa", tenant.getCompanyId());
        String donde = filtros(f, valores);
        String texto = texto(f);
        Object[] r = filas(conTexto(texto, valores) + "SELECT count(*), coalesce(sum(x.hay), 0), "
                + "coalesce(sum(x.hay * coalesce(p.cost, 0)), 0), "
                + "coalesce(sum(x.hay * coalesce(nullif(p.avg_cost, 0), p.cost, 0)), 0), "
                + "coalesce(sum(x.hay * coalesce(p.price, 0)), 0), "
                + "count(*) FILTER (WHERE p.avg_cost <> 0), "
                + "count(*) FILTER (WHERE coalesce(p.purchase_unit, '') <> '' OR coalesce(p.purchase_factor, 1) <> 1) "
                + "FROM " + desde(texto) + " LEFT JOIN (SELECT product_id, sum(quantity) AS cantidad FROM product_stock "
                + "WHERE company_id = :empresa GROUP BY product_id) s ON s.product_id = p.id "
                + "CROSS JOIN LATERAL (SELECT coalesce(s.cantidad, 0) AS hay) x WHERE " + donde + coincide(texto), valores).get(0);
        return new ProductSummary(((Number) r[0]).longValue(), (BigDecimal) r[1], (BigDecimal) r[2], (BigDecimal) r[3],
                (BigDecimal) r[4], ((Number) r[5]).longValue(), ((Number) r[6]).longValue());
    }

    private static String texto(Filter f) {
        String texto = f.text() == null ? "" : f.text().strip();
        return texto.length() > MAX_TEXTO ? texto.substring(0, MAX_TEXTO) : texto;
    }

    private static String filtros(Filter f, Map<String, Object> valores) {
        StringBuilder sb = new StringBuilder("p.company_id = :empresa AND p.review_status IS NULL");
        if (f.itemType() != null && !f.itemType().isBlank()) {
            sb.append(" AND p.item_type = :tipo");
            valores.put("tipo", f.itemType());
        }
        if (f.categoryIds() != null) {
            sb.append(" AND p.category_id IN (:categorias)");
            valores.put("categorias", f.categoryIds());
        }
        if (f.activeOnly()) sb.append(" AND upper(coalesce(p.status, '')) <> 'INACTIVE'");
        if (f.stock() != null) sb.append(" AND ").append(porExistencia(f.stock()));
        return sb.toString();
    }

    /** Cada producto cae en una sola; lo que no lleva existencias (un servicio) nunca falta. */
    private static String porExistencia(String cual) {
        String lleva = "coalesce(p.tracks_stock, TRUE)";
        return switch (cual) {
            case "out" -> lleva + " AND " + EXISTENCIA + " <= 0";
            case "low" -> lleva + " AND " + EXISTENCIA + " > 0 AND " + EXISTENCIA + " < coalesce(p.min_stock, 0)";
            case "ok" -> "(NOT " + lleva + " OR (" + EXISTENCIA + " > 0 AND " + EXISTENCIA + " >= coalesce(p.min_stock, 0)))";
            default -> throw new IllegalStateException("Filtro de existencia no válido: " + cual);
        };
    }

    // ── Las piezas de una consulta con texto (vacías sin él) ─────────────

    private static String conTexto(String texto, Map<String, Object> valores) {
        if (texto.isEmpty()) return "";
        valores.put("texto", texto);
        return """
                WITH q AS (SELECT search_normalize(:texto) AS t),
                     b AS (SELECT upper(:texto) AS codigo,
                                  ARRAY(SELECT x FROM regexp_split_to_table(q.t, ' ') x WHERE x <> '') AS palabras,
                                  ARRAY(SELECT '%' || replace(replace(replace(x, '\\', '\\\\'), '%', '\\%'), '_', '\\_') || '%'
                                          FROM regexp_split_to_table(q.t, ' ') x WHERE x <> '') AS patrones
                             FROM q)
                """;
    }

    private static String desde(String texto) {
        return texto.isEmpty() ? "products p" : "products p CROSS JOIN b";
    }

    private static String coincide(String texto) {
        return texto.isEmpty() ? "" : " AND p.search_text LIKE ALL (b.patrones)";
    }

    /** En el orden que pide una tabla. */
    private static String ordenados(Order orden, String texto, String donde, Map<String, Object> valores) {
        String columna = ORDENES.get(orden.by());
        if (columna == null) throw new IllegalStateException("No se puede ordenar por «" + orden.by() + "»");
        return conTexto(texto, valores) + "SELECT p.id, FALSE AS exacto, count(*) OVER () AS total FROM " + desde(texto)
                + " WHERE " + donde + coincide(texto)
                + " ORDER BY " + columna + (orden.desc() ? " DESC" : " ASC") + " NULLS LAST, p.id";
    }

    /**
     * Primero el código exacto; luego los que tienen las palabras en su nombre (y no
     * solo en la categoría o la descripción), los que las tienen enteras y los de
     * nombre más corto. Quien busca «1/2» no quiere antes el de «1 1/2».
     *
     * <p>{@code search_text} empieza por el nombre: de ahí sale {@code nombre} sin
     * volver a normalizarlo.
     */
    private static String porTexto(String texto, String donde, Map<String, Object> valores) {
        return conTexto(texto, valores) + """
                SELECT p.id,
                       (upper(p.sku) = b.codigo OR EXISTS (SELECT 1 FROM product_barcodes c
                          WHERE c.company_id = p.company_id AND c.product_id = p.id AND upper(c.code) = b.codigo)) AS exacto,
                       count(*) OVER () AS total
                  FROM products p CROSS JOIN b
                 CROSS JOIN LATERAL (SELECT ' ' || left(p.search_text, length(p.name)) || ' ' AS nombre) n
                 WHERE """ + " " + donde + """
                   AND p.search_text LIKE ALL (b.patrones)
                 ORDER BY exacto DESC, (n.nombre LIKE ALL (b.patrones)) DESC,
                       (SELECT count(*) FROM unnest(b.palabras) x WHERE strpos(n.nombre, ' ' || x || ' ') > 0) DESC,
                       length(p.name), p.id
                """;
    }

    /** Los que salen en más ventas (no los de más unidades: un cliente se lleva 500 clavos y otro un martillo). */
    private static String masVendidos(Filter f, String donde, Map<String, Object> valores) {
        String sucursal = "";
        if (f.branchId() != null) {
            sucursal = " AND s.branch_id = :sucursal";
            valores.put("sucursal", f.branchId());
        }
        return """
                SELECT p.id, FALSE AS exacto, count(*) OVER () AS total
                  FROM products p
                  LEFT JOIN (SELECT i.product_id, count(DISTINCT s.id) AS ventas
                               FROM sales s JOIN sale_items i ON i.sale_id = s.id
                              WHERE s.company_id = :empresa AND s.sale_date >= now() - INTERVAL '30 days'
                                AND s.status <> 'cancelled' AND s.doc_type NOT IN ('NCRE', 'NABN')
                                AND i.product_id IS NOT NULL""" + sucursal + """

                              GROUP BY i.product_id) v ON v.product_id = p.id
                 WHERE """ + " " + donde + " ORDER BY v.ventas DESC NULLS LAST, p.id";
    }

    // ── Mantener el texto ────────────────────────────────────────────────

    /** Rehace el texto de un producto con lo que hay guardado en este momento. */
    @Transactional
    public void refresh(Long productId) {
        refresh(List.of(productId));
    }

    @Transactional
    public void refresh(Collection<Long> productIds) {
        if (productIds.isEmpty()) return;
        em.flush();
        // Como un solo valor: un parámetro por producto no cabe en una consulta con miles.
        em.createNativeQuery("""
                UPDATE products SET search_text = product_search_text(id)
                 WHERE company_id = :empresa
                   AND id IN (SELECT CAST(x AS BIGINT) FROM unnest(string_to_array(:ids, ',')) x)
                """)
                .setParameter("empresa", tenant.getCompanyId())
                .setParameter("ids", productIds.stream().map(String::valueOf).collect(Collectors.joining(",")))
                .executeUpdate();
    }

    /** Los productos de una categoría y de todas las que cuelgan de ella: llevan su nombre en el texto. */
    @Transactional
    public void refreshCategory(Long categoryId) {
        em.flush();
        em.createNativeQuery("""
                WITH RECURSIVE rama AS (
                    SELECT id FROM categories WHERE id = :categoria AND company_id = :empresa
                    UNION
                    SELECT h.id FROM categories h JOIN rama r ON h.parent_id = r.id)
                UPDATE products SET search_text = product_search_text(id)
                 WHERE company_id = :empresa AND category_id IN (SELECT id FROM rama)
                """)
                .setParameter("empresa", tenant.getCompanyId())
                .setParameter("categoria", categoryId)
                .executeUpdate();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> filas(String sql, Map<String, Object> valores) {
        Query q = em.createNativeQuery(sql);
        valores.forEach(q::setParameter);
        return q.getResultList();
    }
}
