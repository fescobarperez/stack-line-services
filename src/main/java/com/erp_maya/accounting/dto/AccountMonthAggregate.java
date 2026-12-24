package com.erp_maya.accounting.dto;

import java.math.BigDecimal;

/** Débitos y créditos de una cuenta en un mes, por centro de costo y por estado de la póliza. */
public record AccountMonthAggregate(Long accountId, Long costCenterId, Integer month, String status,
                                    BigDecimal debit, BigDecimal credit) {}
