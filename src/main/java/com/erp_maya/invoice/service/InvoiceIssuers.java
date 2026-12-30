package com.erp_maya.invoice.service;

import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.domain.Establishment;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.company.service.CompanyNames;
import com.erp_maya.invoice.InvoiceIssuer;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

/** Quién emite hoy desde una sucursal, con las mismas claves que el PDF de la cotización. */
@Singleton
public class InvoiceIssuers {

    private final CompanyRepository companies;
    private final CompanySettingRepository settings;

    public InvoiceIssuers(CompanyRepository companies, CompanySettingRepository settings) {
        this.companies = companies;
        this.settings = settings;
    }

    /** El nombre comercial es el del establecimiento; la dirección, la de la sucursal. Lo que no tengan, de Configuración. */
    @Transactional
    public InvoiceIssuer actual(Long companyId, @Nullable Branch b) {
        Company c = companies.findById(companyId).orElse(null);
        Establishment e = b == null ? null : b.getEstablishment();
        return new InvoiceIssuer(
                primero(e == null ? null : e.getCommercialName(), CompanyNames.trade(k -> ajuste(companyId, k), c)),
                CompanyNames.legal(k -> ajuste(companyId, k), c),
                primero(ajuste(companyId, "company.nit"), c == null ? null : c.getNit()),
                primero(b == null ? null : b.getAddress(), e == null ? null : e.getAddress(), ajuste(companyId, "company.address")),
                primero(e == null ? null : e.getPhone(), ajuste(companyId, "company.phone")),
                b == null ? null : b.getName());
    }

    /** Un ajuste de la empresa, o nulo si no lo ha escrito. */
    @Nullable String ajuste(Long companyId, String clave) {
        return settings.findByCompanyIdAndSettingKey(companyId, clave).map(s -> primero(s.getSettingValue())).orElse(null);
    }

    private static String primero(String... valores) {
        for (String v : valores) if (v != null && !v.isBlank()) return v.trim();
        return null;
    }
}
