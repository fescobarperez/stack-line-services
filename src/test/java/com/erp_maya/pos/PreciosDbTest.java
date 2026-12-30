package com.erp_maya.pos;

import com.erp_maya.authorization.service.AuthorizationDefaults;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.dto.ProductRequest.SaleUnit;
import com.erp_maya.catalog.dto.ProductRequest.VolumePrice;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.partner.dto.ClientDtos;
import com.erp_maya.partner.service.ClientService;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.dto.PosProductDtos;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.PosProductService;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.pricing.dto.PriceListDtos;
import com.erp_maya.pricing.service.PriceListService;
import com.erp_maya.quote.dto.ChangeRequestDtos;
import com.erp_maya.quote.dto.QuoteChargeDtos;
import com.erp_maya.quote.dto.QuoteDtos;
import com.erp_maya.quote.service.QuoteChangeRequestService;
import com.erp_maya.quote.service.QuoteService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Listas y volumen: lo que ve la caja, lo que se cobra y lo que se cotiza. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class PreciosDbTest extends CajaConBase {

    private static final Set<String> PUEDE = Set.of("clients|editar", "pricelists|editar");

    @Test
    void la_caja_recibe_los_precios_del_cliente_y_los_cobra() {
        ProductResponse clavo = clavo(List.of(v("12", "5.90"), v("100", "5.25")));
        Long lista = lista("10");
        Long mayorista = cliente(lista);
        assertEquals("12→5.90 volume · 100→5.25 volume", escalones(clavo.id(), null));
        assertEquals("0→5.85 list · 100→5.25 volume", escalones(clavo.id(), mayorista));

        assertEquals("585.00", vender(mayorista, renglon(clavo.id(), "100", "5.85"), "El precio de Clavo es Q 5.25, no Q 5.85.").toPlainString());
        assertEquals("525.00", vender(mayorista, renglon(clavo.id(), "100", "5.25"), null).toPlainString());
        assertEquals("58.50", vender(mayorista, renglon(clavo.id(), "10", "5.85"), null).toPlainString());
        assertEquals("65.00", vender(null, renglon(clavo.id(), "10", "6.50"), null).toPlainString());

        // Con precio propio en la lista, el porcentaje deja de contar para ese producto.
        PriceListDtos.OwnPrice propio = en(() -> listas().setOwnPrice(lista, new PriceListDtos.OwnPriceRequest(clavo.id(), null, n("5"))));
        assertEquals("5.85", propio.percentPrice().toPlainString());
        assertEquals("0→5.00 list", escalones(clavo.id(), mayorista));
        assertEquals(1, en(() -> listas().ownPrices(lista, "CLAV", 0, 20)).getTotalSize());
        assertEquals(0, en(() -> listas().ownPrices(lista, "tornillo", 0, 20)).getTotalSize());
        en(() -> { listas().deleteOwnPrice(lista, propio.id()); return null; });
        assertEquals("0→5.85 list · 100→5.25 volume", escalones(clavo.id(), mayorista));
    }

    /** La regla con que se termina la entrega: un precio alterado en la petición no se cobra sin autorización. */
    @Test
    void un_precio_alterado_pide_autorizacion() {
        en(() -> { ctx.getBean(AuthorizationDefaults.class).seed(empresa); return null; });
        ProductResponse clavo = clavo(null);
        String error = assertThrows(IllegalStateException.class, () -> vender("FACT", clavo.id(), "10", "1.00")).getMessage();
        assertEquals("Un descuento de Q 55.00 (84.6 %) requiere autorización de Gerente.", error);
        assertEquals("El precio de Clavo es Q 6.50, no Q 9.00. Actualiza los precios de la venta antes de cobrar.",
                assertThrows(IllegalStateException.class, () -> vender("FACT", clavo.id(), "10", "9.00")).getMessage());
        assertEquals("Un descuento de Q 65.00 (100.0 %) requiere autorización de Gerente.",
                assertThrows(IllegalStateException.class, () -> vender("FACT", clavo.id(), "10", "0")).getMessage());
        // Hasta 10 % lo permite la regla de descuentos de la empresa, igual que escrito a mano en la caja.
        assertEquals("60.00", vender("FACT", clavo.id(), "10", "6.00").total().toPlainString());
        // La cantidad decide aunque venga partida en dos renglones.
        ProductResponse cable = clavo(List.of(v("12", "5.90")));
        assertEquals("70.80", vender("FACT", List.of(renglon(cable.id(), "6", "5.90"), renglon(cable.id(), "6", "5.90"))).total().toPlainString());
    }

    /** La otra mitad: una cotización y una venta del mismo cliente dan el mismo precio. */
    @Test
    void la_cotizacion_y_la_venta_dan_el_mismo_precio() {
        ProductResponse clavo = clavo(List.of(v("12", "5.90"), v("100", "5.25")));
        Long mayorista = cliente(lista("10"));
        for (String cantidad : List.of("1", "50", "100")) {
            String precio = cotizar(mayorista, clavo.id(), cantidad).items().get(0).unitPrice().toPlainString();
            vender(mayorista, renglon(clavo.id(), cantidad, precio), null);
            assertEquals("100".equals(cantidad) ? "5.25" : "5.85", precio);
        }
        assertEquals("5.90", cotizar(cliente(null), clavo.id(), "12").items().get(0).unitPrice().toPlainString());

        // Cambiar la cantidad cambia el precio…
        // A quien todavía no es cliente se le registra con su nombre, y paga el precio público.
        assertEquals("6.50", cotizar(null, "Vecina Nueva", clavo.id(), "1").items().get(0).unitPrice().toPlainString());

        QuoteDtos.Response q = cotizar(mayorista, clavo.id(), "50");
        assertEquals("5.25", editar(q, "100", null).items().get(0).unitPrice().toPlainString());
        assertEquals("5.85", editar(q, "20", null).items().get(0).unitPrice().toPlainString());
        // …salvo que un vendedor ya lo hubiera cambiado: ese es el trato con el cliente.
        assertEquals("5.00", editar(q, "20", "5.00").items().get(0).unitPrice().toPlainString());
        assertEquals("5.00", editar(q, "100", null).items().get(0).unitPrice().toPlainString());
        assertEquals("500.00", editar(q, "100", null).items().get(0).lineTotal().toPlainString());
    }

    @Test
    void un_cambio_pedido_por_el_cliente_tambien_toma_su_precio() {
        ProductResponse clavo = clavo(List.of(v("100", "5.25")));
        ProductResponse otro = clavo(null);
        QuoteDtos.Response q = cotizar(cliente(lista("10")), clavo.id(), "10");
        QuoteChangeRequestService cambios = ctx.getBean(QuoteChangeRequestService.class);
        Long mas = en(() -> cambios.create(q.id(), new ChangeRequestDtos.CreateRequest("cantidad", clavo.id(), "Clavo", n("100"), null, null, null, null, null))).id();
        Long nuevo = en(() -> cambios.create(q.id(), new ChangeRequestDtos.CreateRequest("agregar", otro.id(), "Clavo", n("3"), null, null, null, null, null))).id();
        QuoteDtos.Response r = en(() -> cambios.apply(q.id(), new ChangeRequestDtos.ApplyRequest("Ana", List.of(
                new ChangeRequestDtos.Decision(mas, "aceptar", null, null, null, null),
                new ChangeRequestDtos.Decision(nuevo, "aceptar", null, null, null, null))), "Ana")).quote();
        assertEquals(List.of("5.25", "5.85"), r.items().stream().map(i -> i.unitPrice().toPlainString()).toList());
    }

    /** El carrito del asistente todavía no tiene cliente: precio público, o el de volumen. */
    @Test
    void la_vista_previa_sin_importe_la_calcula_el_ERP() {
        ProductResponse clavo = clavo(List.of(v("12", "5.90")));
        QuoteChargeDtos.PreviewRequest r = en(() -> ctx.getBean(QuoteService.class).conPrecioPorMedida(new QuoteChargeDtos.PreviewRequest(List.of(
                new QuoteChargeDtos.PreviewLine("p0", n("12"), null, clavo.id(), null, null, null),
                new QuoteChargeDtos.PreviewLine("p1", n("2"), n("99"), clavo.id(), null, null, null)))));
        assertEquals(List.of("70.80", "99"), r.lines().stream().map(l -> l.lineTotal().toPlainString()).toList());
    }

    @Test
    void la_lista_no_aplica_desactivada_ni_sin_el_plan() throws SQLException {
        ProductResponse clavo = clavo(null);
        Long lista = lista("10");
        Long c = cliente(lista);
        en(() -> listas().update(lista, new PriceListDtos.Request("L" + SERIE.incrementAndGet(), n("10"), false)));
        assertEquals("", escalones(clavo.id(), c));
        assertFalse(en(() -> clientes().get(c)).priceList().applies());
        en(() -> listas().update(lista, new PriceListDtos.Request("L" + SERIE.incrementAndGet(), n("10"), true)));
        assertEquals("0→5.85 list", escalones(clavo.id(), c));
        assertTrue(en(() -> clientes().get(c)).priceList().applies());

        nuevo("UPDATE company_subscriptions SET disabled_modules = '[\"commercial\"]' WHERE company_id = ? RETURNING company_id", empresa);
        ctx.getBean(SubscriptionService.class).invalidateAll();
        try {
            assertEquals("", escalones(clavo.id(), c));
            assertEquals("6.50", cotizar(c, clavo.id(), "1").items().get(0).unitPrice().toPlainString());
        } finally {
            nuevo("UPDATE company_subscriptions SET disabled_modules = '[]' WHERE company_id = ? RETURNING company_id", empresa);
            ctx.getBean(SubscriptionService.class).invalidateAll();
        }
    }

    @Test
    void una_lista_con_clientes_no_se_borra_y_su_nombre_no_se_repite() {
        String nombre = "Contratista " + SERIE.incrementAndGet();
        Long lista = en(() -> listas().create(new PriceListDtos.Request(" " + nombre + " ", null, null))).id();
        assertEquals("Ya hay una lista que se llama «" + nombre + "»", assertThrows(IllegalStateException.class,
                () -> en(() -> listas().create(new PriceListDtos.Request(nombre.toUpperCase(), n("5"), null)))).getMessage());
        assertEquals("El porcentaje de la lista va de 0 a menos de 100", assertThrows(IllegalStateException.class,
                () -> en(() -> listas().update(lista, new PriceListDtos.Request(nombre, n("100"), null)))).getMessage());

        Long c = cliente(lista);
        assertEquals(1, en(() -> listas().list()).stream().filter(l -> l.id().equals(lista)).findFirst().orElseThrow().clients());
        assertTrue(assertThrows(IllegalStateException.class, () -> en(() -> { listas().delete(lista); return null; })).getMessage()
                .startsWith("Un cliente usa la lista «" + nombre + "»"));
        en(() -> clientes().update(c, ficha(0L), PUEDE));
        assertNull(en(() -> clientes().get(c)).priceList());
        en(() -> { listas().delete(lista); return null; });
        assertTrue(en(() -> listas().list()).stream().noneMatch(l -> l.id().equals(lista)));
    }

    /** Dar una lista es dar un descuento en todo: editar clientes no alcanza. */
    @Test
    void cambiar_la_lista_del_cliente_pide_su_permiso() {
        Long lista = lista("10");
        Long c = cliente(null);
        Set<String> cajero = Set.of("pos|crear", "clients|crear", "clients|editar");
        for (Runnable r : List.<Runnable>of(() -> en(() -> clientes().update(c, ficha(lista), cajero)),
                () -> en(() -> clientes().create(ficha(lista), cajero)))) {
            assertEquals("Para cambiar la lista de precios de un cliente hace falta permiso de modificar en Listas de precios.",
                    assertThrows(IllegalStateException.class, r::run).getMessage());
        }
        en(() -> clientes().update(c, ficha(lista), PUEDE));
        // Lo demás de la ficha sí lo puede tocar, mande o no la lista que ya tiene.
        assertEquals(lista, en(() -> clientes().update(c, ficha(lista), cajero)).priceList().id());
        assertEquals(lista, en(() -> clientes().update(c, ficha(null), cajero)).priceList().id());
        assertEquals(lista, en(() -> clientes().updateForPatient(c, ficha(null))).priceList().id());
        assertEquals(lista, en(() -> clientes().list("Cliente de precios", io.micronaut.data.model.Pageable.from(0, 100))).getContent().stream()
                .filter(x -> x.id().equals(c)).findFirst().orElseThrow().priceList().id());
    }

    @Test
    void la_ficha_guarda_el_volumen_del_producto_y_el_de_cada_unidad() {
        ProductResponse clavo = en(() -> productos().create(ficha("Clavo", List.of(v("12", "5.90")),
                new SaleUnit(null, "Quintal", n("100"), n("590"), null, null, null, List.of(v("5", "560"))),
                new SaleUnit(null, "Arroba", n("25"), null, null, null, null))));
        assertEquals("12→5.90", volumen(clavo.volumePrices()));
        assertEquals("5→560.00", volumen(unidad(clavo, "Quintal").volumePrices()));
        assertEquals("", volumen(unidad(clavo, "Arroba").volumePrices()));

        PosProductDtos.Product enCaja = en(() -> ctx.getBean(PosProductService.class).list(null, null, central, null, List.of(clavo.id()), 0, 1)).getContent().get(0);
        assertEquals(List.of("5→560.00 volume", "0.48→147.50 volume"), enCaja.saleUnits().stream().map(u -> texto(u.tiers())).toList());

        // Lo que la ficha no manda se queda; lo vacío se quita.
        Long quintal = unidad(clavo, "Quintal").id();
        ProductResponse igual = en(() -> productos().update(clavo.id(), ficha("Clavo", null, new SaleUnit(quintal, "Quintal", n("100"), n("590"), null, null, null))));
        assertEquals("12→5.90 5→560.00", volumen(igual.volumePrices()) + " " + volumen(unidad(igual, "Quintal").volumePrices()));
        ProductResponse otro = en(() -> productos().update(clavo.id(), ficha("Clavo", List.of(v("12", "5.80"), v("50", "5.50")),
                new SaleUnit(quintal, "Quintal", n("100"), n("590"), null, null, null, List.of()))));
        assertEquals("12→5.80 50→5.50", volumen(otro.volumePrices()));
        assertEquals("", volumen(unidad(otro, "Quintal").volumePrices()));
        assertEquals("Desde 5, el precio de Clavo (Quintal) debe ser menor que Q 590.00, que es el público",
                assertThrows(IllegalStateException.class, () -> en(() -> productos().update(clavo.id(), ficha("Clavo", null,
                        new SaleUnit(quintal, "Quintal", n("100"), n("590"), null, null, null, List.of(v("5", "600"))))))).getMessage());
        assertEquals("", volumen(unidad(en(() -> productos().get(clavo.id())), "Quintal").volumePrices()));
    }

    // ── Apoyo ──

    private static PriceListService listas() { return ctx.getBean(PriceListService.class); }

    private static ClientService clientes() { return ctx.getBean(ClientService.class); }

    private static ProductService productos() { return ctx.getBean(ProductService.class); }

    private static ProductResponse clavo(List<VolumePrice> volumen) {
        ProductResponse p = en(() -> productos().create(ficha("Clavo", volumen)));
        ajustar(p.id(), central, "1000");
        return p;
    }

    private static ProductRequest ficha(String nombre, List<VolumePrice> volumen, SaleUnit... unidades) {
        return new ProductRequest("CLV-" + SERIE.incrementAndGet(), nombre, null, n("6.50"), n("4"), "Unidad", null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, List.of(unidades), volumen);
    }

    private static ClientDtos.Request ficha(Long lista) {
        return new ClientDtos.Request("Cliente de precios", "CF", null, null, null, null, null, null, null, null, null, null, lista);
    }

    private static Long lista(String menos) {
        return en(() -> listas().create(new PriceListDtos.Request("Mayorista " + SERIE.incrementAndGet(), n(menos), null))).id();
    }

    private static Long cliente(Long lista) {
        return en(() -> clientes().create(ficha(lista), PUEDE)).id();
    }

    private static String escalones(Long producto, Long cliente) {
        return texto(en(() -> ctx.getBean(PosProductService.class).list(null, null, central, cliente, List.of(producto), 0, 1))
                .getContent().get(0).tiers());
    }

    private static String texto(List<PosProductDtos.Tier> tiers) {
        return String.join(" · ", tiers.stream().map(t -> plano(t.min()) + "→" + t.price().setScale(2) + " " + t.source()).toList());
    }

    private static String volumen(List<VolumePrice> precios) {
        return String.join(" ", precios.stream().map(x -> plano(x.minQuantity()) + "→" + x.price().setScale(2)).toList());
    }

    private static ProductResponse.SaleUnit unidad(ProductResponse p, String nombre) {
        return p.saleUnits().stream().filter(u -> u.name().equals(nombre)).findFirst().orElseThrow();
    }

    /** El total de la venta; con `error`, comprueba que se rechaza así y devuelve lo que habría cobrado. */
    private static BigDecimal vender(Long cliente, SaleDtos.ItemRequest renglon, String error) {
        SaleDtos.Request venta = new SaleDtos.Request(null, "FACT", null, null, null, cliente, central, null, turno, "efectivo", "paid",
                false, null, null, null, List.of(renglon));
        if (error == null) return en(() -> ctx.getBean(SaleService.class).create(venta, null)).total();
        String dijo = assertThrows(IllegalStateException.class, () -> en(() -> ctx.getBean(SaleService.class).create(venta, null))).getMessage();
        assertTrue(dijo.startsWith(error), dijo);
        return renglon.unitPrice().multiply(renglon.quantity()).setScale(2);
    }

    private static QuoteDtos.Response cotizar(Long cliente, Long producto, String cantidad) {
        return cotizar(cliente, null, producto, cantidad);
    }

    private static QuoteDtos.Response cotizar(Long cliente, String nombre, Long producto, String cantidad) {
        return en(() -> ctx.getBean(QuoteService.class).create(new QuoteDtos.Request(null, "client", null, cliente, nombre, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null,
                List.of(new QuoteDtos.ItemRequest(producto, "Clavo", null, n(cantidad), null, null, null, null)), null, null, null, null, null)));
    }

    private static QuoteDtos.Response editar(QuoteDtos.Response q, String cantidad, String precio) {
        QuoteDtos.Response hoy = en(() -> ctx.getBean(QuoteService.class).get(q.id()));
        return en(() -> ctx.getBean(QuoteService.class).update(q.id(), new QuoteDtos.UpdateRequest(hoy.validUntil(), null, null, null,
                List.of(new QuoteDtos.UpdateItemRequest(hoy.items().get(0).id(), "Clavo", n(cantidad), precio == null ? null : n(precio),
                        null, null, null, null, null)), null, null)));
    }

    private static VolumePrice v(String desde, String precio) { return new VolumePrice(n(desde), n(precio)); }

    private static String plano(BigDecimal x) { return x.signum() == 0 ? "0" : x.stripTrailingZeros().toPlainString(); }

    private static BigDecimal n(String x) { return new BigDecimal(x); }
}
