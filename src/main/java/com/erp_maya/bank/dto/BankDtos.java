package com.erp_maya.bank.dto;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class BankDtos {

    private BankDtos() {}

    /**
     * @param balance           el saldo inicial. Solo cuenta al crearla; después lo llevan sus movimientos
     * @param postOpening       registrar la partida del saldo inicial. Solo al crearla, y solo si se pide:
     *                          la empresa puede tenerlo ya en su partida de apertura
     * @param openingDate       de qué día es ese saldo; sin ella, de hoy
     * @param openingBaseAmount cuánto vale en la moneda de la empresa; obligatorio si la cuenta usa otra
     */
    @Serdeable
    public record AccountRequest(@NotBlank String accountCode, String bankName, String accountType,
                                 String currency, String accountNumber, String alias, BigDecimal balance,
                                 String status, LocalDate openedDate, Long glAccountId, Boolean postOpening,
                                 LocalDate openingDate, BigDecimal openingBaseAmount,
                                 Boolean receivesCard, Boolean receivesTransfer) {}

    /**
     * balance y bookBalance son el mismo saldo en libros: el inicial más sus movimientos.
     * Los tres últimos salen de su última conciliación, o van nulos si nunca se ha hecho una.
     */
    @Serdeable
    public record AccountResponse(Long id, String accountCode, String bankName, String accountType,
                                  String currency, String accountNumber, String alias, BigDecimal balance,
                                  BigDecimal bookBalance, String status, LocalDate openedDate,
                                  LocalDate lastMovementDate, Long glAccountId, LocalDate lastStatementDate,
                                  BigDecimal lastStatementBalance, BigDecimal lastDifference,
                                  boolean receivesCard, boolean receivesTransfer) {}

    /**
     * El movimiento que deja un cobro, un pago o un traslado, cuya partida registra quien lo pide.
     * amount va con signo: positivo abona, negativo carga.
     */
    public record MovementRequest(BigDecimal amount, String movementType, String description,
                                  String reference, LocalDate movementDate, Long saleId) {
        public MovementRequest(BigDecimal amount, String movementType, String description,
                               String reference, LocalDate movementDate) {
            this(amount, movementType, description, reference, movementDate, null);
        }
    }

    /**
     * Lo que el banco cobró o pagó y no sale de otro documento.
     *
     * @param kind            comision, interes, cargo o abono (BankMovement)
     * @param amount          siempre positivo: si entra o sale lo dice kind
     * @param baseAmount      cuánto vale en la moneda de la empresa; obligatorio si la cuenta usa otra
     * @param contraAccountId la contrapartida de un cargo o un abono; las otras dos usan su plantilla
     */
    @Serdeable
    public record EntryRequest(@NotBlank String kind, @NotNull BigDecimal amount, BigDecimal baseAmount,
                               Long contraAccountId, LocalDate movementDate, @Size(max = 200) String description,
                               @Size(max = 80) String reference) {}

    @Serdeable
    public record MovementResponse(Long id, Long bankAccountId, LocalDate movementDate, String description,
                                   String reference, String movementType, BigDecimal amount,
                                   BigDecimal runningBalance, Boolean reconciled) {}

    /**
     * Pasa dinero de una cuenta a otra.
     *
     * @param receivedAmount lo que entra en el destino; obligatorio si las monedas son distintas
     * @param baseAmount     cuánto vale en la moneda de la empresa; solo si ninguna de las dos la usa
     * @param allowNegative  registrarla aunque el saldo de origen no alcance
     */
    @Serdeable
    public record TransferRequest(@NotNull Long fromAccountId, @NotNull Long toAccountId, @NotNull BigDecimal amount,
                                  BigDecimal receivedAmount, BigDecimal baseAmount, LocalDate transferDate,
                                  @Size(max = 200) String description, Boolean allowNegative) {}

    /** journalEntryId va nulo si las dos cuentas usan la misma cuenta contable: en el libro no se movió nada. */
    @Serdeable
    public record TransferResponse(String reference, LocalDate transferDate, Long journalEntryId,
                                   List<MovementResponse> movements) {}

    @Serdeable
    public record ReconcileRequest(@NotNull LocalDate statementDate, @NotNull BigDecimal bankBalance, String notes) {}

    @Serdeable
    public record ReconcileResponse(Long id, Long bankAccountId, LocalDate statementDate,
                                    BigDecimal bookBalance, BigDecimal bankBalance, BigDecimal difference,
                                    String status, String notes) {}
}
