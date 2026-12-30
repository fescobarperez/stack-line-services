package com.erp_maya.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Una carga del catálogo desde un archivo. Sus filas (product_load_rows) se leen y escriben por miles, sin entidad. */
@Entity
@Table(name = "product_loads")
public class ProductLoad {

    /** Revisada, sin guardar nada todavía. */
    public static final String REVIEW = "review";
    /** Empezó a guardarse; si se cortó, se sigue. */
    public static final String SAVING = "saving";
    public static final String DONE = "done";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    /** Donde entra la existencia inicial. */
    @Column(name = "branch_id", nullable = false)
    private Long branchId;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(nullable = false)
    private String status = REVIEW;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "new_categories", nullable = false)
    private List<String> newCategories = List.of();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "new_units", nullable = false)
    private List<String> newUnits = List.of();

    /** Lo que suma la existencia inicial: lo estimado al revisar y, ya guardada, lo de su partida. */
    @Column(name = "opening_value", nullable = false)
    private BigDecimal openingValue = BigDecimal.ZERO;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Long getBranchId() { return branchId; }
    public void setBranchId(Long branchId) { this.branchId = branchId; }

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public List<String> getNewCategories() { return newCategories; }
    public void setNewCategories(List<String> newCategories) { this.newCategories = newCategories; }

    public List<String> getNewUnits() { return newUnits; }
    public void setNewUnits(List<String> newUnits) { this.newUnits = newUnits; }

    public BigDecimal getOpeningValue() { return openingValue; }
    public void setOpeningValue(BigDecimal openingValue) { this.openingValue = openingValue; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
}
