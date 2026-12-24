package com.erp_maya.inventory.controller;

import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.InventoryAlertNotifier;
import com.erp_maya.inventory.service.InventoryAlertService;
import com.erp_maya.inventory.service.StockService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.time.LocalDate;
import java.util.List;

@Controller("/api/stock")
public class StockController {

    private final StockService service;
    private final InventoryAlertService alerts;
    private final InventoryAlertNotifier avisos;

    public StockController(StockService service, InventoryAlertService alerts, InventoryAlertNotifier avisos) {
        this.service = service;
        this.alerts = alerts;
        this.avisos = avisos;
    }

    @Get
    public List<StockDtos.StockRow> stock(@Nullable @QueryValue Long branchId,
                                          @Nullable @QueryValue Long productId) {
        return service.listStock(branchId, productId);
    }

    /** Kárdex, lo más reciente primero. `from` y `to` (YYYY-MM-DD, ambos incluidos) acotan el lapso. */
    @Get("/movements")
    public Page<StockDtos.Movement> movements(@Nullable @QueryValue Long productId,
                                              @Nullable @QueryValue LocalDate from, @Nullable @QueryValue LocalDate to,
                                              Pageable pageable) {
        return service.listMovements(productId, from, to, pageable);
    }

    @Post("/adjustments")
    @Status(HttpStatus.CREATED)
    public StockDtos.Movement adjust(@Valid @Body StockDtos.AdjustmentRequest request,
                                     @Nullable Authentication authentication) {
        return service.adjust(request, userId(authentication));
    }

    /** Saldos por lote. `days`: vencen en esos días o menos; `expired=true`: solo vencidos. */
    @Get("/lots")
    public List<StockDtos.LotRow> lots(@Nullable @QueryValue Long branchId, @Nullable @QueryValue Long productId,
                                       @Nullable @QueryValue Integer days, @Nullable @QueryValue Boolean expired,
                                       @Nullable @QueryValue String q) {
        return service.listLots(branchId, productId, days, expired, q);
    }

    /** Lotes por su código, tengan o no existencia (para la trazabilidad). */
    @Get("/lots/find")
    public List<StockDtos.LotInfo> findLots(@QueryValue String code, @Nullable @QueryValue Long productId) {
        return service.findLots(code, productId);
    }

    /** La traza de un lote: sus entradas y salidas. */
    @Get("/lots/{id}/movements")
    public List<StockDtos.Movement> lotMovements(Long id) {
        return service.lotMovements(id);
    }

    @Post("/lots/{id}/write-off")
    @Status(HttpStatus.CREATED)
    public StockDtos.Movement writeOff(Long id, @Valid @Body StockDtos.WriteOffRequest request,
                                       @Nullable Authentication authentication) {
        return service.writeOff(id, request, userId(authentication));
    }

    @Put("/lots/{id}/status")
    public StockDtos.LotRow lotStatus(Long id, @Valid @Body StockDtos.LotStatusRequest request) {
        return service.setLotStatus(id, request);
    }

    /** «Enviarme una prueba»: el resumen de alertas de hoy por WhatsApp al usuario que lo pide. */
    @Post("/alerts/whatsapp-test")
    public StockDtos.AlertTestResult alertsWhatsappTest(@Nullable Authentication authentication) {
        Long userId = userId(authentication);
        Object cid = authentication == null ? null : authentication.getAttributes().get("companyId");
        Long companyId = cid instanceof Number n ? n.longValue() : cid != null ? Long.valueOf(cid.toString()) : null;
        if (userId == null || companyId == null) throw new IllegalStateException("La sesión no trae usuario o empresa.");
        return avisos.probar(companyId, userId);
    }

    /** Qué reponer: lo bajo el mínimo o en el punto de reorden, con el consumo de los últimos `days` días. */
    @Get("/reorder")
    public List<StockDtos.ReorderRow> reorder(@Nullable @QueryValue Integer days) {
        return alerts.reorder(days);
    }

    /** Vencidos, por vencer, bajo mínimo y en punto de reorden: el centro de alertas. */
    @Get("/alerts")
    public StockDtos.AlertReport alerts() {
        return alerts.alerts();
    }

    // ── Ubicaciones (consultorios) ───────────────────────────────────────

    @Get("/locations")
    public List<StockDtos.LocationRow> locations() {
        return service.listLocations();
    }

    @Post("/locations")
    @Status(HttpStatus.CREATED)
    public StockDtos.LocationRow createLocation(@Valid @Body StockDtos.LocationRequest request) {
        return service.createLocation(request);
    }

    @Put("/locations/{id}")
    public StockDtos.LocationRow updateLocation(Long id, @Valid @Body StockDtos.LocationRequest request) {
        return service.updateLocation(id, request);
    }

    /** Reabastecer un consultorio desde la bodega (o mover entre ubicaciones de la misma sucursal). */
    @Post("/relocations")
    @Status(HttpStatus.CREATED)
    public List<StockDtos.Movement> relocate(@Valid @Body StockDtos.RelocationRequest request,
                                             @Nullable Authentication authentication) {
        return service.relocate(request, userId(authentication));
    }

    // ── Mínimos por sucursal y ubicación ─────────────────────────────────

    @Get("/levels")
    public List<StockDtos.LevelRow> levels(@QueryValue Long productId) {
        return service.listLevels(productId);
    }

    @Put("/levels")
    public List<StockDtos.LevelRow> saveLevels(@QueryValue Long productId, @Valid @Body StockDtos.LevelsRequest request) {
        return service.saveLevels(productId, request);
    }

    private static Long userId(@Nullable Authentication authentication) {
        Object uid = authentication == null ? null : authentication.getAttributes().get("userId");
        return uid instanceof Number n ? n.longValue() : uid != null ? Long.valueOf(uid.toString()) : null;
    }
}
