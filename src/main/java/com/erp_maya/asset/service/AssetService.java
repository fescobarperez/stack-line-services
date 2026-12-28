package com.erp_maya.asset.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.service.AccountStatusRules;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.asset.domain.FixedAsset;
import com.erp_maya.asset.dto.AssetDtos;
import com.erp_maya.asset.repository.AssetDepreciationRepository;
import com.erp_maya.asset.repository.FixedAssetRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.sequence.service.DocumentSequenceService;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Activos fijos: altas, cambios y bajas. Lo que pierden de valor cada mes va en {@link DepreciationService}. */
@Singleton
public class AssetService {

    static final String BAJA = "baja";

    // Claves de configuración de las cuentas de la partida de baja (company_settings).
    public static final String KEY_ASSET_ACCOUNT = "asset_disposal.asset_account";
    public static final String KEY_DEPR_ACCOUNT  = "asset_disposal.depreciation_account";
    public static final String KEY_LOSS_ACCOUNT  = "asset_disposal.loss_account";

    private final FixedAssetRepository assets;
    private final AssetDepreciationRepository depreciations;
    private final BranchRepository branches;
    private final AccountRepository accounts;
    private final PostingService posting;
    private final CompanySettingRepository settings;
    private final DocumentSequenceService sequences;
    private final TenantContext tenant;

    public AssetService(FixedAssetRepository assets, AssetDepreciationRepository depreciations,
                        BranchRepository branches, AccountRepository accounts,
                        PostingService posting, CompanySettingRepository settings,
                        DocumentSequenceService sequences, TenantContext tenant) {
        this.sequences = sequences;
        this.assets = assets;
        this.depreciations = depreciations;
        this.branches = branches;
        this.accounts = accounts;
        this.posting = posting;
        this.settings = settings;
        this.tenant = tenant;
    }

    @Transactional
    public List<AssetDtos.Response> list() {
        return assets.findByCompanyId(tenant.getCompanyId()).stream().map(AssetService::toResponse).toList();
    }

    @Transactional
    public AssetDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public List<AssetDtos.DepreciationResponse> depreciationHistory(Long id) {
        find(id);
        return depreciations.findByCompanyIdAndFixedAssetIdOrderByPeriodDateDesc(tenant.getCompanyId(), id)
                .stream().map(d -> new AssetDtos.DepreciationResponse(d.getId(), d.getPeriodDate(),
                        d.getDepreciationAmount(), d.getAccumulatedAmount(), d.getBookValue())).toList();
    }

    @Transactional
    public AssetDtos.Response create(AssetDtos.Request req) {
        FixedAsset a = new FixedAsset();
        a.setCompanyId(tenant.getCompanyId());
        a.setAccumulatedDepreciation(BigDecimal.ZERO);
        apply(a, req);
        if (a.getAssetCode() == null) {
            a.setAssetCode(sequences.next(DocumentSequenceService.Numbered.FIXED_ASSET,
                    n -> assets.existsByCompanyIdAndAssetCode(tenant.getCompanyId(), n)));
        }
        a.setBookValue(a.getPurchaseCost());
        return toResponse(assets.save(a));
    }

    @Transactional
    public AssetDtos.Response update(Long id, AssetDtos.Request req) {
        FixedAsset a = find(id);
        if (BAJA.equals(a.getStatus())) {
            throw new IllegalStateException("Este activo ya está dado de baja: no se puede cambiar.");
        }
        apply(a, req);
        // Con otro costo cambia lo que vale en libros; lo que ya se depreció, no.
        BigDecimal enLibros = a.getPurchaseCost().subtract(a.getAccumulatedDepreciation());
        if (enLibros.signum() < 0) {
            throw new IllegalStateException("El costo no puede ser menor que lo que ya se depreció ("
                    + a.getAccumulatedDepreciation().toPlainString() + ").");
        }
        a.setBookValue(enLibros);
        return toResponse(assets.update(a));
    }

    @Transactional
    public void delete(Long id) {
        FixedAsset a = find(id);
        if (BAJA.equals(a.getStatus()) || a.getAccumulatedDepreciation().signum() > 0) {
            throw new IllegalStateException("Este activo ya tiene partidas en contabilidad: en vez de eliminarlo, dale de baja.");
        }
        assets.delete(a);
    }

    /**
     * Da de baja el activo y genera automáticamente la póliza de disposición
     * usando las cuentas CONFIGURADAS (company_settings):
     *   Dr depreciación acumulada + Dr pérdida en libros = Cr costo del activo.
     * Con el período de esa fecha cerrado, no se da de baja.
     */
    @Transactional
    public AssetDtos.Response dispose(Long id, AssetDtos.DisposeRequest req) {
        Long companyId = tenant.getCompanyId();
        FixedAsset a = find(id);
        if (BAJA.equals(a.getStatus())) {
            throw new IllegalStateException("El activo ya está dado de baja.");
        }
        LocalDate date = req != null && req.disposalDate() != null ? req.disposalDate() : LocalDate.now();
        BigDecimal cost = a.getPurchaseCost() != null ? a.getPurchaseCost() : BigDecimal.ZERO;
        BigDecimal accum = a.getAccumulatedDepreciation() != null ? a.getAccumulatedDepreciation() : BigDecimal.ZERO;
        BigDecimal book = cost.subtract(accum);

        if (cost.compareTo(BigDecimal.ZERO) > 0) {
            Account assetAcc = configuredAccount(KEY_ASSET_ACCOUNT, "activo fijo (costo)", companyId);
            Account deprAcc = configuredAccount(KEY_DEPR_ACCOUNT, "depreciación acumulada", companyId);
            Account lossAcc = configuredAccount(KEY_LOSS_ACCOUNT, "pérdida en baja de activos", companyId);

            JournalEntry saved = posting.post("asset_disposal", null, date,
                    "Baja de activo fijo " + a.getAssetCode() + " · " + a.getName(), a.getAssetCode(),
                    List.of(line(deprAcc, accum, BigDecimal.ZERO),
                            line(lossAcc, book, BigDecimal.ZERO),
                            line(assetAcc, BigDecimal.ZERO, cost)));
            a.setDisposalJournalEntryId(saved.getId());
        }

        a.setStatus(BAJA);
        a.setDisposalDate(date);
        if (req != null && req.notes() != null && !req.notes().isBlank()) a.setNotes(req.notes());
        return toResponse(assets.update(a));
    }

    /** Resuelve la cuenta configurada para una clave; error claro si falta. */
    private Account configuredAccount(String key, String label, Long companyId) {
        CompanySetting s = settings.findByCompanyIdAndSettingKey(companyId, key)
                .orElseThrow(() -> new IllegalStateException(
                        "No hay cuenta configurada para " + label + ". Configúrala en Activos fijos → Configuración contable."));
        Long accountId;
        try {
            accountId = Long.parseLong(s.getSettingValue().trim());
        } catch (Exception e) {
            throw new IllegalStateException("La cuenta configurada para " + label + " no es válida.");
        }
        return accounts.findByIdAndCompanyId(accountId, companyId)
                .map(AccountStatusRules::exigirHabilitada)
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta configurada (" + label + ") no encontrada: " + accountId));
    }

    private static PostingService.Line line(Account account, BigDecimal debit, BigDecimal credit) {
        return new PostingService.Line(null, account.getId(), debit, credit, null, null);
    }

    private void apply(FixedAsset a, AssetDtos.Request req) {
        // Sin código, un activo nuevo toma el siguiente y uno que ya existe conserva el suyo.
        if (req.assetCode() != null && !req.assetCode().isBlank()) {
            String codigo = req.assetCode().trim();
            if (!codigo.equals(a.getAssetCode()) && assets.existsByCompanyIdAndAssetCode(tenant.getCompanyId(), codigo)) {
                throw new IllegalStateException("Ya hay un activo con el código " + codigo + ".");
            }
            a.setAssetCode(codigo);
        }
        a.setName(req.name());
        a.setCategory(req.category());
        a.setPurchaseCost(req.purchaseCost() != null ? req.purchaseCost() : BigDecimal.ZERO);
        a.setAcquiredDate(req.acquiredDate());
        a.setSerial(req.serial());
        if (BAJA.equals(req.status())) {
            throw new IllegalStateException("La baja lleva su partida contable: usa «Dar de baja».");
        }
        if (req.status() != null) a.setStatus(req.status());
        a.setDepreciationRate(req.depreciationRate());
        a.setUsefulLifeYears(req.usefulLifeYears());
        a.setNotes(req.notes());
        a.setBranch(req.branchId() == null ? null
                : branches.findByIdAndCompanyId(req.branchId(), tenant.getCompanyId()).orElse(null));
    }

    private FixedAsset find(Long id) {
        return assets.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Activo fijo " + id + " no encontrado"));
    }

    private static AssetDtos.Response toResponse(FixedAsset a) {
        return new AssetDtos.Response(a.getId(), a.getAssetCode(), a.getName(), a.getCategory(),
                a.getPurchaseCost(), a.getAcquiredDate(), a.getSerial(),
                a.getBranch() != null ? a.getBranch().getId() : null, a.getStatus(),
                a.getDepreciationRate(), a.getUsefulLifeYears(), a.getAccumulatedDepreciation(),
                a.getBookValue(), a.getDisposalDate(), a.getDisposalJournalEntryId(), a.getNotes());
    }
}
