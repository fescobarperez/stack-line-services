package com.erp_maya.catalog.dto;

import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;

/**
 * Los totales de una lista de productos, sin descargarla.
 *
 * @param stock           la suma de sus existencias
 * @param valueCost       existencias × costo base
 * @param valueAvg        existencias × costo promedio (el base, si no tiene promedio)
 * @param valueSale       existencias × precio de venta
 * @param withAvgCost     cuántos tienen costo promedio
 * @param otherPurchaseUnit cuántos se compran en una unidad distinta de la que se guardan
 */
@Serdeable
public record ProductSummary(long products, BigDecimal stock, BigDecimal valueCost, BigDecimal valueAvg,
                             BigDecimal valueSale, long withAvgCost, long otherPurchaseUnit) {}
