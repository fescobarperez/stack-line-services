package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.domain.JournalTemplateLine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cuáles son las cuentas de inventario de una empresa.
 *
 * No hay un ajuste que lo diga: lo deciden las plantillas de Partidas
 * automáticas. Es la cuenta donde cada una carga lo que entra a bodega y abona lo
 * que sale. Normalmente es una sola.
 *
 * La plantilla del propio cuadre no cuenta: si apuntara a otra cuenta por error,
 * esa pasaría por inventario y el cuadre se daría por bueno.
 */
final class InventoryAccounts {

    /** En qué lado de cada caso está el inventario, y con qué monto. */
    private record Seat(PostingCase useCase, String side, String amount) {}

    private static final List<Seat> SEATS = List.of(
            new Seat(PostingCase.COMPRA_RECEPCION, TemplateEvaluator.DEBIT, "costo"),
            new Seat(PostingCase.INVENTARIO_INICIAL, TemplateEvaluator.DEBIT, "costo"),
            new Seat(PostingCase.INVENTARIO_AJUSTE, TemplateEvaluator.DEBIT, "sobrante"),
            new Seat(PostingCase.INVENTARIO_AJUSTE, TemplateEvaluator.CREDIT, "faltante"),
            new Seat(PostingCase.POS_COSTO_VENTA, TemplateEvaluator.CREDIT, "costo"),
            new Seat(PostingCase.PROYECTO_CONSUMO, TemplateEvaluator.CREDIT, "costo"),
            new Seat(PostingCase.SALUD_CONSUMO, TemplateEvaluator.CREDIT, "costo"));

    private InventoryAccounts() {}

    /** @param associated las plantillas asociadas a los casos de uso de la empresa */
    static List<Account> of(List<JournalTemplate> associated) {
        Map<Long, Account> found = new LinkedHashMap<>();
        for (JournalTemplate t : associated) {
            for (JournalTemplateLine l : t.getLines()) {
                boolean inventory = l.getAccount() != null && !Boolean.TRUE.equals(l.getUsesDocumentAccount())
                        && SEATS.stream().anyMatch(s -> s.useCase().code().equals(t.getUseCase())
                                && s.side().equals(l.getSide()) && l.amountKeys().contains(s.amount()));
                if (inventory) found.putIfAbsent(l.getAccount().getId(), l.getAccount());
            }
        }
        List<Account> out = new ArrayList<>(found.values());
        out.sort(Comparator.comparing(Account::getCode));
        return out;
    }
}
