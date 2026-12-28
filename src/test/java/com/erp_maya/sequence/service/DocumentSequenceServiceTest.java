package com.erp_maya.sequence.service;

import com.erp_maya.sequence.domain.DocumentSequence;
import com.erp_maya.sequence.repository.DocumentSequenceRepository;
import com.erp_maya.sequence.service.DocumentSequenceService.Numbered;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.erp_maya.accounting.LibroDePrueba.deLaEmpresa;
import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Los números con el prefijo que la empresa escribe en Configuración. */
class DocumentSequenceServiceTest {

    private final Map<String, String> ajustes = new HashMap<>();
    private final Map<Object, DocumentSequence> series = new HashMap<>();
    private final DocumentSequenceService numeros = new DocumentSequenceService(
            falso(DocumentSequenceRepository.class, Map.of(
                    "lockFor", a -> Optional.ofNullable(series.get(a[1])),
                    "save", a -> { DocumentSequence s = (DocumentSequence) a[0]; series.put(s.getDocType(), s); return s; },
                    "update", a -> a[0])),
            falso(CompanySettingRepository.class, Map.of("findByCompanyIdAndSettingKey", a -> Optional.ofNullable(ajustes.get(a[1])).map(v -> {
                CompanySetting s = new CompanySetting();
                s.setSettingValue(v);
                return s;
            }))), deLaEmpresa());

    @Test
    void cambiarElPrefijoNoReiniciaLaCuentaYLosUsadosSeSaltan() {
        assertEquals("OC-000001", numeros.next(Numbered.PURCHASE_ORDER, n -> false));
        ajustes.put("seq.oc_prefix", " com- ");
        assertEquals("COM-000002", numeros.next(Numbered.PURCHASE_ORDER, n -> false));
        assertEquals("COM-000005", numeros.next(Numbered.PURCHASE_ORDER, Set.of("COM-000003", "COM-000004")::contains));
        // Cada documento lleva su cuenta.
        assertEquals("TR-000001", numeros.next(Numbered.TRANSFER, n -> false));
        assertEquals("AF-000001", numeros.next(Numbered.FIXED_ASSET, n -> false));
    }

    @Test
    void elPrefijoCabeEnSuColumna() {
        assertEquals("OC-", Numbered.PURCHASE_ORDER.prefix("---"));
        assertEquals("OC-", Numbered.PURCHASE_ORDER.prefix(null));
        assertEquals(12, Numbered.PURCHASE_ORDER.prefix("UNPREFIJOLARGUISIMO").length());
    }
}
