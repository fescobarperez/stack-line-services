package com.erp_maya.platform.service;

import com.erp_maya.company.domain.Establishment;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.company.repository.EstablishmentRepository;
import com.erp_maya.platform.dto.PlatformCompanyDtos.EstablishmentIn;
import com.erp_maya.platform.dto.PlatformCompanyDtos.EstablishmentView;
import com.erp_maya.platform.security.PlatformException;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Los establecimientos de una empresa ante la SAT, desde la consola. En producción cada sucursal certifica
 * con el suyo, así que aquí se piden completos: lo que faltara saldría con la dirección de otro local.
 */
@Singleton
public class PlatformEstablishmentService {

    private static final int CODIGO_MAXIMO = 9999;

    private final CompanyRepository empresas;
    private final EstablishmentRepository establecimientos;

    public PlatformEstablishmentService(CompanyRepository empresas, EstablishmentRepository establecimientos) {
        this.empresas = empresas;
        this.establecimientos = establecimientos;
    }

    @Transactional
    public EstablishmentView create(Long companyId, EstablishmentIn in) {
        if (empresas.findById(companyId).isEmpty()) throw PlatformException.notFound("La empresa no existe");
        validar(companyId, null, in);
        Establishment e = new Establishment();
        e.setCompanyId(companyId);
        e.setStatus("active");
        aplicar(e, in);
        return vista(establecimientos.save(e));
    }

    @Transactional
    public EstablishmentView update(Long companyId, Long id, EstablishmentIn in) {
        Establishment e = establecimientos.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> PlatformException.notFound("El establecimiento no existe"));
        validar(companyId, id, in);
        aplicar(e, in);
        return vista(establecimientos.update(e));
    }

    private void validar(Long companyId, @Nullable Long id, EstablishmentIn in) {
        Map<String, String> f = new LinkedHashMap<>();
        boolean repetido = false;
        if (in.satCode() == null || in.satCode() < 1 || in.satCode() > CODIGO_MAXIMO) {
            f.put("satCode", "Número entre 1 y " + CODIGO_MAXIMO);
        } else {
            repetido = establecimientos.findByCompanyId(companyId).stream()
                    .anyMatch(o -> in.satCode().equals(o.getSatCode()) && !o.getId().equals(id));
            if (repetido) f.put("satCode", "La empresa ya tiene un establecimiento con ese número");
        }
        obligatorio("commercialName", in.commercialName(), 100, f);
        obligatorio("address", in.address(), 100, f);
        obligatorio("municipality", in.municipality(), 50, f);
        obligatorio("department", in.department(), 50, f);
        if (texto(in.postalCode()) == null || !in.postalCode().trim().matches("\\d{5}")) f.put("postalCode", "Son cinco dígitos");
        if (texto(in.phone()) != null && in.phone().trim().length() > 40) f.put("phone", "Máximo 40 caracteres");
        if (repetido) throw PlatformException.conflict("SAT_CODE_TAKEN", f.get("satCode"), f);
        if (!f.isEmpty()) throw PlatformException.validation(f);
    }

    private static void obligatorio(String campo, @Nullable String valor, int max, Map<String, String> f) {
        String v = texto(valor);
        if (v == null) f.put(campo, "Es obligatorio");
        else if (v.length() > max) f.put(campo, "Máximo " + max + " caracteres");
    }

    static void aplicar(Establishment e, EstablishmentIn in) {
        e.setSatCode(in.satCode());
        e.setCommercialName(texto(in.commercialName()));
        e.setAddress(texto(in.address()));
        e.setPhone(texto(in.phone()));
        e.setPostalCode(texto(in.postalCode()));
        e.setMunicipality(texto(in.municipality()));
        e.setDepartment(texto(in.department()));
    }

    static EstablishmentView vista(Establishment e) {
        return new EstablishmentView(e.getId(), e.getSatCode(), e.getCommercialName(), e.getAddress(), e.getPhone(),
                e.getPostalCode(), e.getMunicipality(), e.getDepartment());
    }

    private static @Nullable String texto(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
