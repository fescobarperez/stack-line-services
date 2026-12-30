package com.erp_maya.marketing.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.repository.CategoryRepository;
import com.erp_maya.catalog.service.CategoryTree;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.marketing.domain.Promotion;
import com.erp_maya.marketing.dto.PromotionEngineDtos.*;
import com.erp_maya.marketing.repository.PromotionRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Motor de promociones.
 *
 * Vivía en el navegador (src/data/promotions.js) sobre un catálogo quemado de
 * tres promociones de ejemplo, así que las que se configuraban en el módulo de
 * Promociones no se aplicaban nunca y el descuento lo calculaba el cliente.
 *
 * Aquí se evalúa contra las promociones reales y el resultado trae el descuento
 * YA REPARTIDO POR RENGLÓN: las promociones de carrito (monto fijo, mínimo de
 * compra, combo) se prorratean proporcionalmente entre las líneas elegibles,
 * que es lo que permite guardar `sale_items.discount` y `promotion_id`.
 *
 * Un producto puede ir en dos renglones: 1 quintal y 15 libras. Por dentro cada
 * renglón es su posición en el carrito, no su producto.
 */
@Singleton
public class PromotionEngineService {

    private final PromotionRepository promotions;
    private final BranchRepository branches;
    private final CategoryRepository categories;
    private final TenantContext tenant;

    public PromotionEngineService(PromotionRepository promotions, BranchRepository branches,
                                  CategoryRepository categories, TenantContext tenant) {
        this.promotions = promotions;
        this.branches = branches;
        this.categories = categories;
        this.tenant = tenant;
    }

    @Transactional
    public ApplyResponse apply(ApplyRequest req) {
        return apply(req, LocalDate.now(), LocalTime.now());
    }

    /**
     * Con fecha/hora explícitas para poder probarlo sin depender del reloj.
     * Lleva transacción propia: la llamada desde el otro `apply` es interna y
     * no pasa por el proxy, así que no heredaría la sesión.
     */
    @Transactional
    ApplyResponse apply(ApplyRequest req, LocalDate today, LocalTime now) {
        return calcular(req.items() == null ? List.of() : req.items(), eligible(req, today, now));
    }

    /**
     * Lo más que las promociones de hoy pueden rebajar de cada renglón, en el orden en
     * que vienen: con esto el ERP comprueba que un descuento que dice ser de promoción lo sea.
     *
     * No mira el tipo de cliente, porque se elige en la caja y la venta no lo
     * guarda, y acepta la que terminó hace menos de una hora: el carrito se
     * armó con ella vigente.
     */
    @Transactional
    public List<BigDecimal> maximoPorRenglon(ApplyRequest req) {
        return maximoPorRenglon(req, LocalDate.now(), LocalTime.now());
    }

    @Transactional
    List<BigDecimal> maximoPorRenglon(ApplyRequest req, LocalDate today, LocalTime now) {
        List<Promotion> promos = vigentes(req.branchId(), today)
                .filter(p -> matchesHour(p, now) || matchesHour(p, now.minusHours(1))).toList();
        return calcular(req.items(), promos).lines().stream().map(LineDiscount::discount).toList();
    }

    /** Un renglón del carrito y su posición, que es como se reparte el descuento. */
    private record Linea(int pos, CartItem item) {

        BigDecimal importe() { return item.unitPrice().multiply(item.quantity()); }

        /**
         * En la unidad del producto. «Precio especial» y «lleva 3, paga 2» se configuran para
         * ella: Q 6 la libra no es el precio del quintal, ni un 3x2 en cervezas regala una caja.
         */
        boolean enSuUnidad() { return item.saleUnitId() == null; }
    }

    private ApplyResponse calcular(List<CartItem> items, List<Promotion> promos) {
        if (items.isEmpty()) return new ApplyResponse(List.of(), List.of(), BigDecimal.ZERO);

        BigDecimal subtotal = items.stream()
                .map(i -> i.unitPrice().multiply(i.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<Linea> lineas = new ArrayList<>();
        for (int k = 0; k < items.size(); k++) lineas.add(new Linea(k, items.get(k)));

        // Descuento acumulado por renglón y quién lo aportó.
        Map<Integer, BigDecimal> perLine = new HashMap<>();
        Map<Integer, BigDecimal> topContributor = new HashMap<>();   // renglón -> mayor aporte
        Map<Integer, Long> linePromotion = new HashMap<>();          // renglón -> promotionId
        List<AppliedPromotion> applied = new ArrayList<>();

        List<Category> arbol = categories.findByCompanyId(tenant.getCompanyId());
        for (Promotion p : promos) {
            Set<String> deCategoria = CategoryTree.nombresConSubcategorias(arbol, p.getCategory());
            Map<Integer, BigDecimal> share = switch (String.valueOf(p.getPromoType())) {
                case "pct_desc"   -> pctDesc(p, lineas, deCategoria);
                case "nxm"        -> nxm(p, lineas, deCategoria);
                case "precio_esp" -> specialPrice(p, lineas);
                case "monto_fijo" -> spread(p.getValue(), lineas, l -> alcanza(p, l.item(), deCategoria));
                // El mínimo es del ticket entero; lo que se rebaja, solo de lo que alcanza.
                case "min_compra" -> subtotal.compareTo(nz(p.getMinCompra())) >= 0
                        ? spread(p.getValue(), lineas, l -> alcanza(p, l.item(), deCategoria)) : Map.of();
                case "combo"      -> combo(p, lineas);
                default           -> Map.of();
            };
            BigDecimal total = share.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.signum() <= 0) continue;

            applied.add(new AppliedPromotion(p.getId(), p.getName(), label(p), total));
            share.forEach((linea, amount) -> {
                perLine.merge(linea, amount, BigDecimal::add);
                // sale_items guarda UNA promoción por renglón: se conserva la que
                // más aportó. El detalle completo queda en promotion_usage.
                if (amount.compareTo(topContributor.getOrDefault(linea, BigDecimal.ZERO)) > 0) {
                    topContributor.put(linea, amount);
                    linePromotion.put(linea, p.getId());
                }
            });
        }

        List<LineDiscount> lines = lineas.stream()
                .map(l -> new LineDiscount(l.item().productId(),
                        perLine.getOrDefault(l.pos(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP),
                        linePromotion.get(l.pos()), l.item().saleUnitId()))
                .toList();
        BigDecimal totalDiscount = lines.stream()
                .map(LineDiscount::discount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ApplyResponse(applied, lines, totalDiscount);
    }

    // ── Filtro de vigencia ───────────────────────────────────────────────
    private List<Promotion> eligible(ApplyRequest req, LocalDate today, LocalTime now) {
        String clientType = req.clientType() == null ? "Consumidor final" : req.clientType();
        return vigentes(req.branchId(), today)
                .filter(p -> matchesHour(p, now))
                .filter(p -> p.getClientType() == null || "Todos".equals(p.getClientType())
                        || p.getClientType().equals(clientType))
                .toList();
    }

    /** Las activas de esa fecha y ese día en esa sucursal, sin mirar la hora ni a quién. */
    private Stream<Promotion> vigentes(Long branchId, LocalDate today) {
        List<Branch> sucursales = branches.findByCompanyId(tenant.getCompanyId());
        return promotions.findByCompanyId(tenant.getCompanyId()).stream()
                .filter(p -> "active".equals(p.getStatus()))
                .filter(p -> p.getDateStart() == null || !today.isBefore(p.getDateStart()))
                .filter(p -> p.getDateEnd() == null || !today.isAfter(p.getDateEnd()))
                .filter(p -> matchesDay(p.getDays(), today.getDayOfWeek().getValue() - 1))
                .filter(p -> matchesBranch(p.getBranches(), branchId, sucursales));
    }

    /**
     * La promoción guarda el nombre de la sucursal, o «Todas». Un nombre que no es
     * de ninguna sucursal de la empresa no restringe: la pantalla ofrecía una lista
     * de ejemplo y esas promociones siempre se aplicaron en todas.
     */
    static boolean matchesBranch(String nombre, Long branchId, List<Branch> sucursales) {
        if (nombre == null || nombre.isBlank() || "Todas".equalsIgnoreCase(nombre.trim())) return true;
        List<Long> ids = sucursales.stream()
                .filter(b -> nombre.trim().equalsIgnoreCase(b.getName())).map(Branch::getId).toList();
        return ids.isEmpty() || ids.contains(branchId);
    }

    /** `days` es "5,6" (0 = lunes, 6 = domingo), como lo guarda el módulo de Promociones. */
    private static boolean matchesDay(String days, int dow) {
        if (days == null || days.isBlank()) return true;
        for (String d : days.split(",")) {
            if (d.trim().equals(String.valueOf(dow))) return true;
        }
        return false;
    }

    private static boolean matchesHour(Promotion p, LocalTime now) {
        if (p.getHoraInicio() == null || p.getHoraInicio().isBlank()
                || p.getHoraFin() == null || p.getHoraFin().isBlank()) return true;
        try {
            return !now.isBefore(LocalTime.parse(p.getHoraInicio()))
                    && !now.isAfter(LocalTime.parse(p.getHoraFin()));
        } catch (Exception e) {
            return true;   // horario mal formado no debe bloquear la venta
        }
    }

    // ── Cálculo por tipo ─────────────────────────────────────────────────
    private static Map<Integer, BigDecimal> pctDesc(Promotion p, List<Linea> lineas, Set<String> deCategoria) {
        BigDecimal pct = nz(p.getValue());
        Map<Integer, BigDecimal> out = new LinkedHashMap<>();
        for (Linea l : lineas) {
            if (!alcanza(p, l.item(), deCategoria)) continue;
            out.put(l.pos(), l.importe().multiply(pct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
        }
        return out;
    }

    /** Si la promoción le toca a este renglón: al producto elegido; si no hay, a su categoría; y si tampoco, a todo. */
    private static boolean alcanza(Promotion p, CartItem i, Set<String> deCategoria) {
        if (conTexto(p.getProduct())) return p.getProduct().trim().equalsIgnoreCase(nombre(i));
        return deCategoria.isEmpty() || esDe(i, deCategoria);
    }

    private static boolean conTexto(String s) { return s != null && !s.isBlank(); }

    private static String nombre(CartItem i) { return i.name() == null ? "" : i.name().trim(); }

    private static boolean esDe(CartItem i, Set<String> categorias) {
        return i.category() != null && categorias.contains(i.category().trim().toLowerCase());
    }

    /**
     * Lleva N y paga M: en un 3x2, de cada tres se regala una. Sin producto ni
     * categoría no se aplica a nada; un 2x1 de toda la tienda no se pone sin querer.
     */
    private static Map<Integer, BigDecimal> nxm(Promotion p, List<Linea> lineas, Set<String> deCategoria) {
        if (!nxmValido(p) || !conTexto(p.getProduct()) && deCategoria.isEmpty()) return Map.of();
        Map<Integer, BigDecimal> out = new LinkedHashMap<>();
        for (Linea l : lineas) {
            CartItem i = l.item();
            if (!l.enSuUnidad() || !alcanza(p, i, deCategoria)) continue;
            int qty = i.quantity().intValue();
            int free = (qty / p.getNxmN()) * (p.getNxmN() - p.getNxmM());
            if (free > 0) out.put(l.pos(), i.unitPrice().multiply(BigDecimal.valueOf(free)));
        }
        return out;
    }

    /** Se paga al menos una y menos de las que se llevan. */
    static boolean nxmValido(Promotion p) {
        return p.getNxmN() != null && p.getNxmM() != null && p.getNxmM() >= 1 && p.getNxmM() < p.getNxmN();
    }

    private static Map<Integer, BigDecimal> specialPrice(Promotion p, List<Linea> lineas) {
        if (!conTexto(p.getProduct())) return Map.of();
        Map<Integer, BigDecimal> out = new LinkedHashMap<>();
        for (Linea l : lineas) {
            CartItem i = l.item();
            if (!l.enSuUnidad() || !alcanza(p, i, Set.of())) continue;
            BigDecimal diff = i.unitPrice().subtract(nz(p.getValue()));
            if (diff.signum() > 0) out.put(l.pos(), diff.multiply(i.quantity()));
        }
        return out;
    }

    private static Map<Integer, BigDecimal> combo(Promotion p, List<Linea> lineas) {
        List<Linea> inCombo = conTexto(p.getProduct()) ? delCombo(p.getProduct(), lineas) : List.of();
        if (inCombo.isEmpty()) return Map.of();
        BigDecimal base = inCombo.stream().map(Linea::importe).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = base.multiply(nz(p.getValue())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return spread(total, inCombo, l -> true);
    }

    /**
     * Los renglones que forman el combo «A, B», o ninguno si falta alguno. Se
     * buscan los nombres del carrito en vez de partir por comas, porque hay
     * productos que las llevan en el nombre.
     */
    private static List<Linea> delCombo(String productos, List<Linea> lineas) {
        List<String> nombres = lineas.stream().map(l -> nombre(l.item()).toLowerCase()).filter(n -> !n.isEmpty())
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        Set<String> estan = new HashSet<>();
        String resto = productos.trim().toLowerCase();
        while (!resto.isEmpty()) {
            String r = resto;
            Optional<String> n = nombres.stream().filter(x -> r.startsWith(x)
                    && (r.length() == x.length() || r.substring(x.length()).stripLeading().startsWith(","))).findFirst();
            if (n.isEmpty()) return List.of();
            estan.add(n.get());
            resto = r.substring(n.get().length()).stripLeading();
            if (resto.startsWith(",")) resto = resto.substring(1).stripLeading();
        }
        return lineas.stream().filter(l -> estan.contains(nombre(l.item()).toLowerCase())).toList();
    }

    /**
     * Reparte un descuento de carrito entre los renglones, proporcional a su
     * importe. Sin esto no se podría anotar en `sale_items` a qué línea
     * corresponde cada quetzal descontado.
     */
    private static Map<Integer, BigDecimal> spread(BigDecimal amount, List<Linea> lineas, Predicate<Linea> filter) {
        BigDecimal total = nz(amount);
        if (total.signum() <= 0) return Map.of();
        List<Linea> target = lineas.stream().filter(filter).toList();
        BigDecimal base = target.stream().map(Linea::importe).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (base.signum() <= 0) return Map.of();
        if (total.compareTo(base) > 0) total = base;   // nunca más que lo que vale

        Map<Integer, BigDecimal> out = new LinkedHashMap<>();
        BigDecimal assigned = BigDecimal.ZERO;
        for (int k = 0; k < target.size(); k++) {
            Linea l = target.get(k);
            BigDecimal share;
            if (k == target.size() - 1) {
                share = total.subtract(assigned);       // el último absorbe el redondeo
            } else {
                share = l.importe().multiply(total).divide(base, 2, RoundingMode.HALF_UP);
                assigned = assigned.add(share);
            }
            out.put(l.pos(), share);
        }
        return out;
    }

    private static String label(Promotion p) {
        return switch (String.valueOf(p.getPromoType())) {
            case "pct_desc"   -> nz(p.getValue()).stripTrailingZeros().toPlainString() + "% desc"
                    + (conTexto(p.getProduct()) ? " en " + p.getProduct()
                       : conTexto(p.getCategory()) ? " en " + p.getCategory() : "");
            case "nxm"        -> p.getNxmN() + "×" + p.getNxmM() + ": "
                    + (conTexto(p.getProduct()) ? p.getProduct() : p.getCategory());
            case "precio_esp" -> "Precio especial: " + p.getProduct();
            case "monto_fijo" -> "Descuento fijo Q" + nz(p.getValue()).stripTrailingZeros().toPlainString();
            case "min_compra" -> "Desc. mínimo de compra";
            case "combo"      -> "Combo: " + p.getProduct();
            default           -> p.getName();
        };
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}
