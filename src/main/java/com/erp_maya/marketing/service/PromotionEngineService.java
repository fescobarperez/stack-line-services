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
import java.util.stream.Collectors;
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
     * Lo más que las promociones de hoy pueden rebajar de cada producto: con esto
     * el ERP comprueba que un descuento que dice ser de promoción lo sea.
     *
     * No mira el tipo de cliente, porque se elige en la caja y la venta no lo
     * guarda, y acepta la que terminó hace menos de una hora: el carrito se
     * armó con ella vigente.
     */
    @Transactional
    public Map<Long, BigDecimal> maximoPorProducto(ApplyRequest req) {
        return maximoPorProducto(req, LocalDate.now(), LocalTime.now());
    }

    @Transactional
    Map<Long, BigDecimal> maximoPorProducto(ApplyRequest req, LocalDate today, LocalTime now) {
        List<Promotion> promos = vigentes(req.branchId(), today)
                .filter(p -> matchesHour(p, now) || matchesHour(p, now.minusHours(1))).toList();
        return calcular(req.items(), promos).lines().stream()
                .collect(Collectors.toMap(LineDiscount::productId, LineDiscount::discount, BigDecimal::max));
    }

    private ApplyResponse calcular(List<CartItem> items, List<Promotion> promos) {
        if (items.isEmpty()) return new ApplyResponse(List.of(), List.of(), BigDecimal.ZERO);

        BigDecimal subtotal = items.stream()
                .map(i -> i.unitPrice().multiply(i.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Descuento acumulado por renglón y quién lo aportó.
        Map<Long, BigDecimal> perLine = new LinkedHashMap<>();
        Map<Long, BigDecimal> topContributor = new HashMap<>();   // productId -> mayor aporte
        Map<Long, Long> linePromotion = new HashMap<>();          // productId -> promotionId
        List<AppliedPromotion> applied = new ArrayList<>();

        List<Category> arbol = categories.findByCompanyId(tenant.getCompanyId());
        for (Promotion p : promos) {
            Set<String> deCategoria = CategoryTree.nombresConSubcategorias(arbol, p.getCategory());
            Map<Long, BigDecimal> share = switch (String.valueOf(p.getPromoType())) {
                case "pct_desc"   -> pctDesc(p, items, deCategoria);
                case "nxm"        -> nxm(p, items, deCategoria);
                case "precio_esp" -> specialPrice(p, items);
                case "monto_fijo" -> spread(p.getValue(), items, i -> alcanza(p, i, deCategoria));
                // El mínimo es del ticket entero; lo que se rebaja, solo de lo que alcanza.
                case "min_compra" -> subtotal.compareTo(nz(p.getMinCompra())) >= 0
                        ? spread(p.getValue(), items, i -> alcanza(p, i, deCategoria)) : Map.of();
                case "combo"      -> combo(p, items);
                default           -> Map.of();
            };
            BigDecimal total = share.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.signum() <= 0) continue;

            applied.add(new AppliedPromotion(p.getId(), p.getName(), label(p), total));
            share.forEach((productId, amount) -> {
                perLine.merge(productId, amount, BigDecimal::add);
                // sale_items guarda UNA promoción por renglón: se conserva la que
                // más aportó. El detalle completo queda en promotion_usage.
                if (amount.compareTo(topContributor.getOrDefault(productId, BigDecimal.ZERO)) > 0) {
                    topContributor.put(productId, amount);
                    linePromotion.put(productId, p.getId());
                }
            });
        }

        List<LineDiscount> lines = items.stream()
                .map(i -> new LineDiscount(i.productId(),
                        perLine.getOrDefault(i.productId(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP),
                        linePromotion.get(i.productId())))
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
    private static Map<Long, BigDecimal> pctDesc(Promotion p, List<CartItem> items, Set<String> deCategoria) {
        BigDecimal pct = nz(p.getValue());
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (CartItem i : items) {
            if (!alcanza(p, i, deCategoria)) continue;
            BigDecimal base = i.unitPrice().multiply(i.quantity());
            out.put(i.productId(), base.multiply(pct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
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
    private static Map<Long, BigDecimal> nxm(Promotion p, List<CartItem> items, Set<String> deCategoria) {
        if (!nxmValido(p) || !conTexto(p.getProduct()) && deCategoria.isEmpty()) return Map.of();
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (CartItem i : items) {
            if (!alcanza(p, i, deCategoria)) continue;
            int qty = i.quantity().intValue();
            int free = (qty / p.getNxmN()) * (p.getNxmN() - p.getNxmM());
            if (free > 0) out.put(i.productId(), i.unitPrice().multiply(BigDecimal.valueOf(free)));
        }
        return out;
    }

    /** Se paga al menos una y menos de las que se llevan. */
    static boolean nxmValido(Promotion p) {
        return p.getNxmN() != null && p.getNxmM() != null && p.getNxmM() >= 1 && p.getNxmM() < p.getNxmN();
    }

    private static Map<Long, BigDecimal> specialPrice(Promotion p, List<CartItem> items) {
        if (!conTexto(p.getProduct())) return Map.of();
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (CartItem i : items) {
            if (!alcanza(p, i, Set.of())) continue;
            BigDecimal diff = i.unitPrice().subtract(nz(p.getValue()));
            if (diff.signum() > 0) out.put(i.productId(), diff.multiply(i.quantity()));
        }
        return out;
    }

    private static Map<Long, BigDecimal> combo(Promotion p, List<CartItem> items) {
        List<CartItem> inCombo = conTexto(p.getProduct()) ? delCombo(p.getProduct(), items) : List.of();
        if (inCombo.isEmpty()) return Map.of();
        BigDecimal base = inCombo.stream()
                .map(i -> i.unitPrice().multiply(i.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = base.multiply(nz(p.getValue())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return spread(total, inCombo, i -> true);
    }

    /**
     * Los renglones que forman el combo «A, B», o ninguno si falta alguno. Se
     * buscan los nombres del carrito en vez de partir por comas, porque hay
     * productos que las llevan en el nombre.
     */
    private static List<CartItem> delCombo(String productos, List<CartItem> items) {
        List<String> nombres = items.stream().map(i -> nombre(i).toLowerCase()).filter(n -> !n.isEmpty())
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
        return items.stream().filter(i -> estan.contains(nombre(i).toLowerCase())).toList();
    }

    /**
     * Reparte un descuento de carrito entre los renglones, proporcional a su
     * importe. Sin esto no se podría anotar en `sale_items` a qué línea
     * corresponde cada quetzal descontado.
     */
    private static Map<Long, BigDecimal> spread(BigDecimal amount, List<CartItem> items,
                                                java.util.function.Predicate<CartItem> filter) {
        BigDecimal total = nz(amount);
        if (total.signum() <= 0) return Map.of();
        List<CartItem> target = items.stream().filter(filter).toList();
        BigDecimal base = target.stream()
                .map(i -> i.unitPrice().multiply(i.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (base.signum() <= 0) return Map.of();
        if (total.compareTo(base) > 0) total = base;   // nunca más que lo que vale

        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        BigDecimal assigned = BigDecimal.ZERO;
        for (int k = 0; k < target.size(); k++) {
            CartItem i = target.get(k);
            BigDecimal share;
            if (k == target.size() - 1) {
                share = total.subtract(assigned);       // el último absorbe el redondeo
            } else {
                share = i.unitPrice().multiply(i.quantity())
                        .multiply(total).divide(base, 2, RoundingMode.HALF_UP);
                assigned = assigned.add(share);
            }
            out.put(i.productId(), share);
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
