package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.dto.AccountDtos;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Locale;

@Singleton
public class AccountService {

    private final AccountRepository repository;
    private final AccountUsageService usage;
    private final CompanySettingRepository settings;
    private final TenantContext tenant;

    public AccountService(AccountRepository repository, AccountUsageService usage,
                          CompanySettingRepository settings, TenantContext tenant) {
        this.repository = repository;
        this.usage = usage;
        this.settings = settings;
        this.tenant = tenant;
    }

    @Transactional
    public List<AccountDtos.Response> list() {
        return repository.findByCompanyIdOrderByCode(tenant.getCompanyId())
                .stream().map(AccountService::toResponse).toList();
    }

    @Transactional
    public AccountDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public AccountDtos.Response create(AccountDtos.Request req) {
        Account a = new Account();
        a.setCompanyId(tenant.getCompanyId());
        apply(a, req);
        return toResponse(repository.save(a));
    }

    @Transactional
    public AccountDtos.Response update(Long id, AccountDtos.Request req) {
        Account a = find(id);
        // Cambiarle el nivel a una cuenta con subcuentas dejaría a sus hijas
        // colgando de un nivel que ya no es el de arriba.
        if (req.level() != null && !req.level().equals(a.getLevel()) && repository.existsByParentId(a.getId())) {
            throw new IllegalStateException("La cuenta " + a.getCode()
                    + " tiene subcuentas: no se le puede cambiar el nivel.");
        }
        if (req.parentId() != null && req.parentId().equals(a.getId())) {
            throw new IllegalStateException("Una cuenta no puede ser su propia cuenta padre.");
        }
        // Volverla agrupadora la saca de las partidas igual que suspenderla:
        // con la «Caja» de la plantilla de ventas, detendría el punto de venta.
        if (Boolean.TRUE.equals(a.getAllowsEntries()) && Boolean.FALSE.equals(req.allowsEntries())) {
            String error = usage.of(a).groupingError(a.getCode());
            if (error != null) throw new IllegalStateException(error);
        }
        apply(a, req);
        return toResponse(repository.update(a));
    }

    /** Dónde se usa la cuenta y qué permite eso. */
    @Transactional
    public AccountDtos.Usage usage(Long id) {
        AccountUsage u = usage.of(find(id));
        return new AccountDtos.Usage(u.canDelete(), u.canSuspend(), u.uses().stream()
                .map(x -> new AccountDtos.UsageItem(x.kind().name().toLowerCase(Locale.ROOT),
                        x.count(), x.names(), x.blocking())).toList());
    }

    /**
     * Se borra solo una cuenta que nadie usa ({@link AccountUsage}): borrarla
     * con subcuentas, movimientos o algo que la apunte rompería el árbol o el
     * libro. Para esas está la suspensión.
     */
    @Transactional
    public void delete(Long id) {
        Account a = find(id);
        String error = usage.of(a).deleteError(a.getCode());
        if (error != null) throw new IllegalStateException(error);
        // Las claves posting.* que ya nadie lee no impiden borrarla, pero
        // tampoco deben quedar apuntando a una cuenta que no existe.
        usage.ajustesDe(a).forEach(settings::delete);
        repository.delete(a);
    }

    /** La saca de las partidas nuevas sin tocar su historia. */
    @Transactional
    public AccountDtos.Response suspend(Long id) {
        Account a = find(id);
        if (AccountStatusRules.suspendida(a)) return toResponse(a);
        String error = usage.of(a).suspendError(a.getCode());
        if (error != null) throw new IllegalStateException(error);
        a.setActive(Boolean.FALSE);
        return toResponse(repository.update(a));
    }

    @Transactional
    public AccountDtos.Response enable(Long id) {
        Account a = find(id);
        Account padre = a.getParent();
        if (padre != null && AccountStatusRules.suspendida(padre)) {
            throw new IllegalStateException("La cuenta padre " + padre.getCode()
                    + " está suspendida; habilítala primero.");
        }
        a.setActive(Boolean.TRUE);
        return toResponse(repository.update(a));
    }

    private void apply(Account a, AccountDtos.Request req) {
        Account padre = resolveParent(req.parentId());
        // De una suspendida no cuelga nada nuevo; la que ya colgaba se puede seguir editando.
        boolean cambiaDePadre = padre != null && (a.getParent() == null || !padre.getId().equals(a.getParent().getId()));
        if (cambiaDePadre && AccountStatusRules.suspendida(padre)) {
            throw new IllegalStateException("La cuenta padre " + padre.getCode()
                    + " está suspendida; habilítala antes de colgarle subcuentas.");
        }
        // El árbol tiene que estar completo: nivel N cuelga de uno de nivel N − 1.
        String error = AccountTreeRules.validar(req.level(),
                padre != null ? padre.getCode() : null, padre != null ? padre.getLevel() : null);
        if (error != null) throw new IllegalStateException(error);

        a.setCode(req.code().trim());
        a.setName(req.name().trim());
        a.setLevel(req.level());
        a.setNormalBalance(req.normalBalance());
        a.setAllowsEntries(req.allowsEntries() != null ? req.allowsEntries() : Boolean.TRUE);
        a.setParent(padre);
    }

    private Account resolveParent(Long parentId) {
        if (parentId == null) {
            return null;
        }
        return repository.findByIdAndCompanyId(parentId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta padre " + parentId + " no encontrada"));
    }

    private Account find(Long id) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta " + id + " no encontrada"));
    }

    private static AccountDtos.Response toResponse(Account a) {
        Account p = a.getParent();
        return new AccountDtos.Response(a.getId(), a.getCode(), a.getName(),
                p != null ? p.getId() : null, p != null ? p.getCode() : null,
                a.getLevel(), a.getNormalBalance(), a.getAllowsEntries(), a.getActive());
    }
}
