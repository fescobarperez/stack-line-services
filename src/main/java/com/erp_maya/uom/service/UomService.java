package com.erp_maya.uom.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.catalog.service.SellStep;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.uom.domain.UnitOfMeasure;
import com.erp_maya.uom.domain.UomConversion;
import com.erp_maya.uom.dto.UomDtos;
import com.erp_maya.uom.repository.UnitOfMeasureRepository;
import com.erp_maya.uom.repository.UomConversionRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Unidades de medida y sus conversiones. */
@Singleton
public class UomService {

    private static final BigDecimal MAX_FACTOR = new BigDecimal("1000000");

    private final UnitOfMeasureRepository units;
    private final UomConversionRepository conversions;
    private final ProductRepository products;
    private final TenantContext tenant;

    public UomService(UnitOfMeasureRepository units, UomConversionRepository conversions, ProductRepository products,
                      TenantContext tenant) {
        this.units = units;
        this.conversions = conversions;
        this.products = products;
        this.tenant = tenant;
    }

    // ── Unidades ──────────────────────────────────────────────────────────
    @Transactional
    public List<UomDtos.UnitResponse> listUnits() {
        return units.findByCompanyId(tenant.getCompanyId()).stream().map(UomService::toUnit).toList();
    }

    @Transactional
    public UomDtos.UnitResponse createUnit(UomDtos.UnitRequest req) {
        UnitOfMeasure u = new UnitOfMeasure();
        u.setCompanyId(tenant.getCompanyId());
        applyUnit(u, req);
        return toUnit(units.save(u));
    }

    @Transactional
    public UomDtos.UnitResponse updateUnit(Long id, UomDtos.UnitRequest req) {
        UnitOfMeasure u = findUnit(id);
        applyUnit(u, req);
        return toUnit(units.update(u));
    }

    @Transactional
    public void deleteUnit(Long id) {
        units.delete(findUnit(id));
    }

    // ── Unidad de compra de un producto ───────────────────────────────────
    /** Es la misma de la ficha del producto; al recibir una compra, la cantidad se multiplica por el factor. */
    @Transactional
    public UomDtos.PurchaseUnitResponse updatePurchaseUnit(Long productId, UomDtos.PurchaseUnitRequest req) {
        Product p = products.findByIdAndCompanyId(productId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + productId + " no encontrado"));
        String unidad = req.purchaseUnit() == null || req.purchaseUnit().isBlank() ? null : req.purchaseUnit().strip();
        p.setPurchaseUnit(unidad);
        p.setPurchaseFactor(factorDeCompra(unidad, req.purchaseFactor()));
        Product guardado = products.update(p);
        return new UomDtos.PurchaseUnitResponse(guardado.getId(), guardado.getUnit(), guardado.getPurchaseUnit(),
                guardado.getPurchaseFactor());
    }

    /** Cuántas unidades de existencia trae la de compra. Sin unidad de compra es 1: se compra como se guarda. */
    static BigDecimal factorDeCompra(@Nullable String unidad, @Nullable BigDecimal factor) {
        if (unidad == null) return BigDecimal.ONE;
        // La columna guarda 6 decimales.
        BigDecimal f = factor == null ? BigDecimal.ZERO : factor.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        if (f.signum() <= 0) {
            throw new IllegalStateException("Indica cuántas unidades trae cada " + unidad + ": debe ser mayor que cero");
        }
        if (f.compareTo(MAX_FACTOR) > 0) {
            throw new IllegalStateException("Son demasiadas unidades por " + unidad + ": el máximo es "
                    + MAX_FACTOR.toPlainString());
        }
        return f;
    }

    // ── Conversiones ──────────────────────────────────────────────────────
    @Transactional
    public List<UomDtos.ConversionResponse> listConversions() {
        return conversions.findByCompanyId(tenant.getCompanyId()).stream().map(UomService::toConversion).toList();
    }

    @Transactional
    public UomDtos.ConversionResponse createConversion(UomDtos.ConversionRequest req) {
        UomConversion c = new UomConversion();
        c.setCompanyId(tenant.getCompanyId());
        c.setFromUom(findUnit(req.fromUomId()));
        c.setToUom(findUnit(req.toUomId()));
        c.setFactor(req.factor());
        return toConversion(conversions.save(c));
    }

    @Transactional
    public void deleteConversion(Long id) {
        UomConversion c = conversions.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Conversión " + id + " no encontrada"));
        conversions.delete(c);
    }

    private void applyUnit(UnitOfMeasure u, UomDtos.UnitRequest req) {
        u.setCode(req.code());
        u.setName(req.name());
        u.setSymbol(req.symbol());
        u.setUomType(req.uomType());
        u.setIsBase(req.isBase() != null ? req.isBase() : Boolean.FALSE);
        u.setActive(req.active() != null ? req.active() : Boolean.TRUE);
        if (req.sellStep() != null) u.setSellStep(SellStep.valido(req.sellStep()));
    }

    private UnitOfMeasure findUnit(Long id) {
        return units.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Unidad " + id + " no encontrada"));
    }

    private static UomDtos.UnitResponse toUnit(UnitOfMeasure u) {
        return new UomDtos.UnitResponse(u.getId(), u.getCode(), u.getName(), u.getSymbol(),
                u.getUomType(), u.getIsBase(), u.getActive(), u.getSellStep());
    }

    private static UomDtos.ConversionResponse toConversion(UomConversion c) {
        return new UomDtos.ConversionResponse(c.getId(),
                c.getFromUom() != null ? c.getFromUom().getId() : null,
                c.getFromUom() != null ? c.getFromUom().getCode() : null,
                c.getToUom() != null ? c.getToUom().getId() : null,
                c.getToUom() != null ? c.getToUom().getCode() : null,
                c.getFactor());
    }
}
