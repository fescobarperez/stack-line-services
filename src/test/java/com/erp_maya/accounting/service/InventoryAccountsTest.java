package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.domain.JournalTemplateLine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryAccountsTest {

    /** Las plantillas por defecto, con el código de cada cuenta también como id. */
    private static List<JournalTemplate> porDefecto() {
        List<JournalTemplate> out = new ArrayList<>();
        for (var d : DefaultPostingTemplates.TEMPLATES) {
            JournalTemplate t = new JournalTemplate();
            t.setUseCase(d.useCase().code());
            for (var l : d.lines()) {
                JournalTemplateLine n = new JournalTemplateLine();
                n.setSide(l.side());
                n.setAccount(cuenta(l.accountCode()));
                n.setUsesDocumentAccount(l.usesDocumentAccount());
                n.setAmounts(String.join(",", l.amounts()));
                t.addLine(n);
            }
            out.add(t);
        }
        return out;
    }

    private static Account cuenta(String codigo) {
        Account a = new Account();
        a.setId(Long.valueOf(codigo));
        a.setCode(codigo);
        return a;
    }

    private static List<String> codigos(List<JournalTemplate> plantillas) {
        return InventoryAccounts.of(plantillas).stream().map(Account::getCode).toList();
    }

    @Test
    void conLasPlantillasPorDefectoEsSoloLaDeInventario() {
        assertEquals(List.of("110301"), codigos(porDefecto()));
    }

    @Test
    void cadaCasoQueTocaInventarioLaDaPorSiSolo() {
        // Un caso nuevo que mueva inventario tiene que estar en la lista: si no, su cuenta se quedaría fuera del cuadre.
        // El propio cuadre no: su plantilla se comprueba contra las demás.
        for (JournalTemplate t : porDefecto()) {
            boolean laUsa = !t.getUseCase().equals("inventario.cuadre") && t.getLines().stream().anyMatch(l -> l.getAccount().getCode().equals("110301"));
            assertEquals(laUsa ? List.of("110301") : List.of(), codigos(List.of(t)), t.getUseCase());
        }
    }

    @Test
    void siUnaPlantillaUsaOtraCuentaSeSumanLasDos() {
        List<JournalTemplate> todas = porDefecto();
        todas.stream().filter(t -> t.getUseCase().equals("compra.recepcion")).findFirst().orElseThrow()
                .getLines().get(0).setAccount(cuenta("110302"));
        assertEquals(List.of("110301", "110302"), codigos(todas));
        assertTrue(codigos(List.of()).isEmpty());
    }
}
