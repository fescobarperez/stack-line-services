package com.erp_maya.bank.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.bank.domain.BankAccount;
import com.erp_maya.bank.domain.BankMovement;
import com.erp_maya.bank.dto.BankDtos;
import com.erp_maya.bank.repository.BankMovementRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Unos bancos en memoria: anotan sus movimientos y todos usan la cuenta contable 110102. */
public class BancoDePrueba extends BankService {

    public final List<BankMovement> movimientos = new ArrayList<>();
    public final BankMovementRepository repositorio = LibroDePrueba.falso(BankMovementRepository.class, Map.of(
            "findById", a -> movimientos.stream().filter(m -> m.getId().equals(a[0])).findFirst(),
            "findByCompanyIdAndSaleId", a -> movimientos.stream().filter(m -> a[1].equals(m.getSaleId())).toList()));

    public BancoDePrueba() {
        super(null, null, null, null, null, null, null, null);
    }

    @Override
    public BankDtos.MovementResponse addMovement(Long accountId, BankDtos.MovementRequest req) {
        BankAccount a = new BankAccount();
        a.setId(accountId);
        BankMovement m = new BankMovement();
        m.setId(500L + movimientos.size());
        m.setBankAccount(a);
        m.setAmount(req.amount());
        m.setMovementType(req.movementType());
        m.setDescription(req.description());
        m.setReference(req.reference());
        m.setSaleId(req.saleId());
        movimientos.add(m);
        return new BankDtos.MovementResponse(m.getId(), accountId, req.movementDate(), req.description(), req.reference(),
                req.movementType(), req.amount(), null, false);
    }

    @Override public Long glAccountFor(Long accountId) { return 110102L; }

    @Override public BigDecimal amountFor(Long accountId, BigDecimal monto, BigDecimal enLaCuenta) {
        return enLaCuenta != null ? enLaCuenta : monto;
    }

    /** «1 deposito 100 Tarjeta FAC-1»: cuenta, tipo, monto y texto. */
    public List<String> resumen() {
        return movimientos.stream().map(m -> m.getBankAccount().getId() + " " + m.getMovementType() + " "
                + m.getAmount().stripTrailingZeros().toPlainString() + " " + m.getDescription()).toList();
    }
}
