package com.erp_maya.pos.service;

import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.marketing.dto.PromotionEngineDtos.ApplyRequest;
import com.erp_maya.marketing.service.PromotionEngineService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** El descuento libre se mide completo: el de la venta, el de los renglones y el que se disfraza de promoción. */
class SaleDiscountPolicyTest {

    private final Sale venta = new Sale();
    private AuthorizationGate.Operacion pedida;
    private ApplyRequest carrito;
    /** Los precios de la ficha, por renglón. Los que no están cuestan lo que mandó la caja. */
    private final Map<Integer, String> enLaFicha = new HashMap<>();

    SaleDiscountPolicyTest() {
        Branch b = new Branch();
        b.setId(3L);
        venta.setBranch(b);
        venta.setDocNumber("FAC-1");
    }

    @Test
    void sinDescuentoNoPregunta() {
        renglon(1L, "100", "2", "0", null);
        assertNull(revisar("0", null));
        assertNull(revisar("-50", null), "un descuento negativo no cuenta ni compensa otro");
        assertNull(pedida);
    }

    @Test
    void elDeLaVentaSeMideSobreElPrecioCompleto() {
        renglon(1L, "300", "2", "0", null);
        assertEquals(5L, revisar("500", 5L));
        assertEquals("pos_discount", pedida.tipo());
        assertEquals(new BigDecimal("500.00"), pedida.monto());
        assertEquals(new BigDecimal("83.333"), pedida.porcentaje());
        assertEquals(3L, pedida.sucursalId());
        assertEquals("FAC-1", pedida.documento());
        assertEquals("Un descuento de Q 500.00 (83.3 %) requiere autorización de Supervisor.",
                assertThrows(IllegalStateException.class, () -> revisar("500", null)).getMessage());
    }

    @Test
    void elDeRenglonSumaAunqueElDeLaVentaVengaNegativo() {
        renglon(1L, "100", "1", "15", null);
        renglon(null, "100", "1", "5", null);
        revisar("-20", 5L);
        assertEquals(new BigDecimal("20.00"), pedida.monto());
        assertEquals(new BigDecimal("10.000"), pedida.porcentaje());
    }

    @Test
    void elDePromocionNoLaPideMientrasSeaDeLaPromocion() {
        renglon(1L, "100", "1", "20.01", 9L);   // el motor da 20: un centavo es redondeo
        assertNull(revisar("0", null));
        assertNull(pedida);
        assertEquals(1, carrito.items().size());

        renglon(2L, "100", "1", "60", 9L);      // de ese producto no hay promoción
        revisar("0", 5L);
        assertEquals(new BigDecimal("60.00"), pedida.monto());
        assertEquals(new BigDecimal("30.000"), pedida.porcentaje());
    }

    @Test
    void unRenglonEnNegativoTambienRebaja() {
        renglon(1L, "100", "1", "0", null);
        renglon(null, "-40", "1", "0", null);
        revisar("0", 5L);
        assertEquals(new BigDecimal("40.00"), pedida.monto());
        assertEquals(new BigDecimal("40.000"), pedida.porcentaje());
    }

    @Test
    void elMismoProductoEnDosRenglonesVaJuntoAlMotor() {
        renglon(1L, "100", "1", "10", 9L);
        renglon(1L, "100", "2", "10", 9L);
        assertNull(revisar("0", null));
        assertEquals(1, carrito.items().size());
        assertEquals(new BigDecimal("3"), carrito.items().get(0).quantity());
    }

    /** Cambiar el precio en la petición no se salta la autorización. */
    @Test
    void unPrecioMasBajoQueElDeLaFichaEsDescuento() {
        renglon(1L, "6.50", "10", "0", null);
        renglon(2L, "100", "1", "0", null);
        enLaFicha.put(0, "10.00");
        assertEquals("Un descuento de Q 35.00 (17.5 %) requiere autorización de Supervisor.",
                assertThrows(IllegalStateException.class, () -> revisar("0", null)).getMessage());
        assertEquals(5L, revisar("15", 5L));
        assertEquals(new BigDecimal("50.00"), pedida.monto(), "se suma al de la venta");
        assertEquals(new BigDecimal("25.000"), pedida.porcentaje(), "sobre lo que debía costar: Q 200");
    }

    @Test
    void unPrecioMasAltoSeRechazaSalvoEnNotaDeDebito() {
        renglon(1L, "6.50", "12", "0", null);
        enLaFicha.put(0, "5.9");
        assertEquals("El precio de Producto 1 es Q 5.90, no Q 6.50. Actualiza los precios de la venta antes de cobrar.",
                assertThrows(IllegalStateException.class, () -> revisar("0", 5L)).getMessage());
        venta.setDocType("NDEB");
        assertNull(revisar("0", null));
    }

    /** La promoción de la libra no cubre un descuento puesto en el quintal. */
    @Test
    void otraUnidadDelMismoProductoEsOtroRenglon() {
        renglon(1L, "100", "1", "20", 9L);
        renglon(1L, "500", "1", "50", 9L);
        venta.getItems().get(1).setSaleUnitId(7L);
        revisar("0", 5L);
        assertEquals(new BigDecimal("50.00"), pedida.monto());
        assertEquals(List.of(1L, 1L), carrito.items().stream().map(i -> i.productId()).toList());
    }

    private void renglon(Long producto, String precio, String cantidad, String descuento, Long promocion) {
        SaleItem i = new SaleItem();
        if (producto != null) {
            Product p = new Product();
            p.setId(producto);
            p.setName("Producto " + producto);
            i.setProduct(p);
        }
        i.setUnitPrice(new BigDecimal(precio));
        i.setQuantity(new BigDecimal(cantidad));
        i.setDiscount(new BigDecimal(descuento));
        i.setPromotionId(promocion);
        venta.addItem(i);
    }

    private Long revisar(String sobreElTotal, Long auth) {
        AuthorizationGate gate = new AuthorizationGate(null, null, null, null) {
            @Override public Long exigir(Operacion op, Long autorizacion, UnaryOperator<String> falta) {
                pedida = op;
                if (autorizacion == null) throw new IllegalStateException(falta.apply("Supervisor"));
                return autorizacion;
            }
        };
        PromotionEngineService motor = new PromotionEngineService(null, null, null, null) {
            /** Q 20 para el producto 1 en su unidad; nada para lo demás. */
            @Override public List<BigDecimal> maximoPorRenglon(ApplyRequest req) {
                carrito = req;
                return req.items().stream().map(i -> i.productId() == 1L && i.saleUnitId() == null
                        ? new BigDecimal("20") : BigDecimal.ZERO).toList();
            }
        };
        SalePrices precios = new SalePrices(null, null) {
            @Override public List<BigDecimal> de(Sale v) {
                List<BigDecimal> out = new ArrayList<>();
                for (int k = 0; k < v.getItems().size(); k++) {
                    SaleItem i = v.getItems().get(k);
                    out.add(i.getProduct() == null ? null : enLaFicha.containsKey(k) ? new BigDecimal(enLaFicha.get(k)) : i.getUnitPrice());
                }
                return out;
            }
        };
        return new SaleDiscountPolicy(gate, motor, precios).revisar(venta, new BigDecimal(sobreElTotal), auth);
    }
}
