package com.erp_maya.salud.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.pos.domain.SaleOrigin;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.repository.CashRegisterRepository;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.salud.domain.Appointment;
import com.erp_maya.salud.domain.AppointmentRow;
import com.erp_maya.salud.domain.AppointmentSupply;
import com.erp_maya.salud.domain.AppointmentType;
import com.erp_maya.salud.domain.Charge;
import com.erp_maya.salud.domain.ChargeGroup;
import com.erp_maya.salud.domain.PatientGuardian;
import com.erp_maya.salud.domain.PatientPackage;
import com.erp_maya.salud.domain.SaludCredit;
import com.erp_maya.salud.dto.CajaClinicaDtos;
import com.erp_maya.salud.dto.CajaDtos;
import com.erp_maya.salud.repository.AppointmentRepository;
import com.erp_maya.salud.repository.AppointmentRowRepository;
import com.erp_maya.salud.repository.AppointmentSupplyRepository;
import com.erp_maya.salud.repository.AppointmentTypeRepository;
import com.erp_maya.salud.repository.ChargeGroupRepository;
import com.erp_maya.salud.repository.ChargeRepository;
import com.erp_maya.salud.repository.PatientGuardianRepository;
import com.erp_maya.salud.repository.PatientPackageRepository;
import com.erp_maya.salud.repository.SaludCreditRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.erp_maya.salud.service.SaludAccess.BILLING;
import static com.erp_maya.salud.service.SaludAccess.CREAR;
import static com.erp_maya.salud.service.SaludAccess.EDITAR;
import static com.erp_maya.salud.service.SaludAccess.VER;

/**
 * Caja de la clínica (fase 2b de insumos clínicos): cobrar una o varias citas
 * con una sola factura, con la consulta, los insumos registrados en cada cita
 * y servicios extra.
 *
 *   - Solo con la lista de insumos cerrada (si la empresa lo exige, que es lo
 *     que viene): así no se factura sin saber qué se usó.
 *   - El único renglón automático es la consulta, al precio del tipo de cita;
 *     cambiarlo o descontar pide `salud_billing|editar`. Un paquete la cubre.
 *   - Los insumos van a la factura sin producto: la existencia ya salió al
 *     cerrar la lista, con su lote. Los servicios extra sí llevan producto
 *     (no tienen existencias).
 *   - Se factura por defecto al responsable de pago (si la empresa lo prefiere
 *     y el paciente lo tiene), y se puede cambiar: el paciente, consumidor
 *     final u otro cliente.
 *   - Cada cita conserva su cobro; todos apuntan a la misma venta y al mismo
 *     grupo. Anular uno anula el grupo (ver SaludBillingService.voidCharge).
 *   - El saldo a favor (anticipo) del paciente paga parte o todo (fase 5,
 *     mejora 2): el anticipo ya se facturó al recibirlo, así que lo aplicado
 *     va como descuento de los renglones de sus citas (origen «anticipo») y
 *     la factura sale solo por el resto; si lo cubre todo, no hay factura.
 *     El saldo de un paciente solo paga sus propias citas.
 *
 * La factura sale por SaleService en el turno de caja abierto de quien cobra.
 */
@Singleton
public class SaludCajaClinicaService {

    private static final int LIMITE_COLA = 300;
    private static final BigDecimal MAX_CANTIDAD = new BigDecimal("99999");

    private final AppointmentRepository appointments;
    private final AppointmentRowRepository rows;
    private final AppointmentTypeRepository types;
    private final AppointmentSupplyRepository supplies;
    private final ChargeRepository charges;
    private final ChargeGroupRepository groups;
    private final PatientPackageRepository patientPackages;
    private final PatientGuardianRepository guardians;
    private final ClientRepository clients;
    private final ProductRepository products;
    private final CashRegisterRepository registers;
    private final SaleService saleService;
    private final SaludSettingsService settings;
    private final SaludCreditRepository credits;
    private final TenantContext tenant;

    public SaludCajaClinicaService(AppointmentRepository appointments, AppointmentRowRepository rows,
                                   AppointmentTypeRepository types, AppointmentSupplyRepository supplies,
                                   ChargeRepository charges, ChargeGroupRepository groups,
                                   PatientPackageRepository patientPackages, PatientGuardianRepository guardians,
                                   ClientRepository clients, ProductRepository products,
                                   CashRegisterRepository registers, SaleService saleService,
                                   SaludSettingsService settings, SaludCreditRepository credits,
                                   TenantContext tenant) {
        this.appointments = appointments;
        this.rows = rows;
        this.types = types;
        this.supplies = supplies;
        this.charges = charges;
        this.groups = groups;
        this.patientPackages = patientPackages;
        this.guardians = guardians;
        this.clients = clients;
        this.products = products;
        this.registers = registers;
        this.saleService = saleService;
        this.settings = settings;
        this.credits = credits;
        this.tenant = tenant;
    }

    // ── Cola ─────────────────────────────────────────────────────────────

    /** Citas atendidas o en atención sin cobrar, de `from` a `to` (por defecto, los últimos 30 días). */
    @Transactional
    public List<CajaClinicaDtos.QueueItem> queue(SaludAccess.Actor actor, @Nullable LocalDate from,
                                                 @Nullable LocalDate to, @Nullable Long professionalId) {
        actor.require(BILLING, VER);
        LocalDate hoy = PatientRules.today();
        LocalDate hasta = to == null ? hoy : to;
        LocalDate desde = from == null ? hasta.minusDays(30) : from;
        if (desde.isAfter(hasta)) throw new IllegalStateException("La fecha inicial es posterior a la final.");
        if (ChronoUnit.DAYS.between(desde, hasta) > 366) throw new IllegalStateException("El rango es de hasta un año.");
        boolean requiere = settings.billing().requireSuppliesClosed();
        Map<Long, CajaClinicaDtos.BillTo> responsables = new HashMap<>();
        return rows.porCobrar(tenant.getCompanyId(), desde.atStartOfDay(AgendaRules.GUATEMALA).toInstant(),
                        hasta.plusDays(1).atStartOfDay(AgendaRules.GUATEMALA).toInstant(),
                        professionalId == null ? 0 : professionalId, LIMITE_COLA).stream()
                .map(r -> {
                    CajaClinicaDtos.BillTo pagador = responsables.computeIfAbsent(r.getPatientId(), this::responsable);
                    String estado = r.getSuppliesStatus() == null ? SaludSuppliesService.PENDIENTE : r.getSuppliesStatus();
                    return new CajaClinicaDtos.QueueItem(r.getId(), r.getStartsAt(), r.getStatus(), r.getPatientId(),
                            r.getPatientName(), r.getRecordNumber(), r.getProfessionalId(), r.getProfessionalName(),
                            r.getTypeName(), r.getTypePrice(), estado, CajaClinicaRules.listo(estado, requiere),
                            r.getEncounterStatus(), pagador == null ? null : pagador.clientId(),
                            pagador == null ? null : pagador.name());
                }).toList();
    }

    // ── Cuenta ───────────────────────────────────────────────────────────

    /** La cuenta de las citas elegidas: consulta, paquetes que sirven, insumos y a quién facturar. */
    @Transactional
    public CajaClinicaDtos.Account preview(SaludAccess.Actor actor, CajaClinicaDtos.PreviewRequest req) {
        actor.require(BILLING, VER);
        List<Appointment> citas = citas(req.appointmentIds());
        SaludSettingsService.Billing ajustes = settings.billing();
        LocalDate hoy = PatientRules.today();
        List<CajaClinicaDtos.AppointmentAccount> cuentas = new ArrayList<>();
        for (Appointment a : citas) {
            AppointmentRow r = rows.findByIdAndCompanyId(a.getId(), a.getCompanyId()).orElseThrow();
            AppointmentType tipo = tipo(a.getTypeId());
            List<CajaDtos.PatientPackageView> paquetes = CajaRules.aplicables(
                            patientPackages.findByPatientIdAndCompanyIdAndStatusOrderByPurchasedAt(
                                    a.getPatientId(), a.getCompanyId(), CajaRules.PK_ACTIVO), a.getTypeId(), hoy)
                    .stream().map(p -> CajaRules.toView(p, tipo.getName(), hoy)).toList();
            List<CajaClinicaDtos.SupplyLine> lineas = insumos(a);
            String estado = estadoInsumos(a);
            cuentas.add(new CajaClinicaDtos.AppointmentAccount(a.getId(), a.getStartsAt(), a.getStatus(),
                    a.getPatientId(), r.getPatientName(), tipo.getId(), tipo.getName(), r.getProfessionalName(),
                    tipo.getPrice(), paquetes, estado, CajaClinicaRules.listo(estado, ajustes.requireSuppliesClosed()),
                    lineas, lineas.stream().map(CajaClinicaDtos.SupplyLine::total).reduce(BigDecimal.ZERO, BigDecimal::add),
                    r.getEncounterStatus()));
        }
        List<CajaClinicaDtos.BillTo> opciones = opciones(citas);
        return new CajaClinicaDtos.Account(cuentas, CajaClinicaRules.porDefecto(opciones, ajustes.billToDefault()),
                opciones, turno(actor) != null, ajustes.requireSuppliesClosed(), actor.can(BILLING, EDITAR),
                saldosAFavor(cuentas), ajustes.applyCreditDefault());
    }

    /** El saldo a favor de cada paciente de la cuenta que lo tiene. */
    private List<CajaClinicaDtos.PatientCredit> saldosAFavor(List<CajaClinicaDtos.AppointmentAccount> cuentas) {
        List<CajaClinicaDtos.PatientCredit> out = new ArrayList<>();
        Set<Long> vistos = new HashSet<>();
        for (CajaClinicaDtos.AppointmentAccount c : cuentas) {
            if (!vistos.add(c.patientId())) continue;
            BigDecimal saldo = CajaRules.cero(credits.balance(c.patientId(), tenant.getCompanyId()));
            if (saldo.signum() > 0) out.add(new CajaClinicaDtos.PatientCredit(c.patientId(), c.patientName(), CajaRules.q(saldo)));
        }
        return out;
    }

    // ── Cobro ────────────────────────────────────────────────────────────

    private record Calculo(Appointment cita, AppointmentType tipo, @Nullable PatientPackage paquete,
                           BigDecimal precio, BigDecimal descuento, BigDecimal servicio, BigDecimal valorServicio,
                           BigDecimal insumos, BigDecimal extras, List<SaleDtos.ItemRequest> renglones) {
        BigDecimal total() { return servicio.add(insumos).add(extras); }
    }

    /** Cobra las citas con una sola factura (o sin factura, si todo lo cubren paquetes). */
    @Transactional
    public CajaClinicaDtos.GroupResult charge(SaludAccess.Actor actor, CajaClinicaDtos.GroupChargeRequest req) {
        actor.require(BILLING, CREAR);
        Long companyId = tenant.getCompanyId();
        List<Long> ids = req.appointments().stream().map(CajaClinicaDtos.AppointmentCharge::appointmentId).toList();
        List<Appointment> citas = citas(ids);
        Map<Long, Appointment> porId = citas.stream().collect(Collectors.toMap(Appointment::getId, Function.identity()));
        boolean requiere = settings.billing().requireSuppliesClosed();
        boolean variosPacientes = citas.stream().map(Appointment::getPatientId).distinct().count() > 1;
        LocalDate hoy = PatientRules.today();

        List<Calculo> calculos = new ArrayList<>();
        for (CajaClinicaDtos.AppointmentCharge ac : req.appointments()) {
            Appointment a = porId.get(ac.appointmentId());
            List<SaleDtos.ItemRequest> renglones = new ArrayList<>();
            String estado = estadoInsumos(a);
            if (!CajaClinicaRules.listo(estado, requiere)) {
                throw new IllegalStateException("La cita del " + AgendaRules.fechaLarga(a.getStartsAt())
                        + " todavía no tiene sus insumos registrados: el médico debe registrarlos o marcar que no se usaron.");
            }
            AppointmentType tipo = tipo(a.getTypeId());
            String paciente = nombrePaciente(a.getPatientId());

            // La consulta: con paquete no se factura; sin él, al precio de lista o al que se indique.
            PatientPackage paquete = null;
            BigDecimal precio;
            BigDecimal descuento = BigDecimal.ZERO;
            BigDecimal servicio;
            BigDecimal valorServicio;
            if (ac.patientPackageId() != null) {
                paquete = patientPackages.findByIdAndCompanyId(ac.patientPackageId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException("Paquete " + ac.patientPackageId() + " no encontrado"));
                if (!paquete.getPatientId().equals(a.getPatientId())) throw new IllegalStateException("Ese paquete es de otro paciente.");
                if (!CajaRules.sirve(paquete, a.getTypeId(), hoy)) {
                    throw new IllegalStateException("El paquete «" + paquete.getName() + "» no sirve para esta cita.");
                }
                precio = CajaRules.valorSesion(paquete.getPrice(), paquete.getSessionsTotal());
                servicio = BigDecimal.ZERO;
                valorServicio = precio;
            } else {
                if (CajaClinicaRules.cambiaPrecio(ac.price(), tipo.getPrice(), ac.discount())) actor.require(BILLING, EDITAR);
                BigDecimal lista = ac.price() != null ? ac.price() : tipo.getPrice();
                if (lista == null) {
                    throw new IllegalStateException("El tipo «" + tipo.getName() + "» no tiene precio: indica cuánto se cobra.");
                }
                precio = CajaRules.monto(lista, "el precio de la consulta", true);
                descuento = CajaRules.monto(CajaRules.cero(ac.discount()), "el descuento", true);
                if (descuento.compareTo(precio) > 0) throw new IllegalStateException("El descuento no puede ser mayor que el precio.");
                servicio = precio.subtract(descuento);
                valorServicio = servicio;
                if (precio.signum() > 0) {
                    renglones.add(new SaleDtos.ItemRequest(null,
                            CajaClinicaRules.concepto(tipo.getName() + " — " + AgendaRules.fechaLarga(a.getStartsAt()), paciente, variosPacientes),
                            BigDecimal.ONE, precio, descuento.signum() > 0 ? descuento : null, null, null));
                }
            }

            // Insumos registrados: sin producto (la existencia ya salió al cerrar la lista).
            BigDecimal insumos = BigDecimal.ZERO;
            for (CajaClinicaDtos.SupplyLine s : insumos(a)) {
                if (s.total().signum() <= 0) continue;
                renglones.add(new SaleDtos.ItemRequest(null, CajaClinicaRules.concepto("Insumo: " + s.name(), paciente, variosPacientes),
                        s.quantity(), s.unitPrice(), null, null, null));
                insumos = insumos.add(s.total());
            }

            // Servicios extra: productos sin existencias.
            BigDecimal extras = BigDecimal.ZERO;
            for (CajaClinicaDtos.ExtraRequest ex : ac.extras() == null ? List.<CajaClinicaDtos.ExtraRequest>of() : ac.extras()) {
                Product p = products.findByIdAndCompanyId(ex.productId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException("Producto " + ex.productId() + " no encontrado"));
                if (StockService.tracksStock(p)) {
                    throw new IllegalStateException(p.getName() + " lleva existencias: regístralo en los insumos de la cita.");
                }
                BigDecimal cantidad = SuppliesRules.cantidad(ex.quantity(), MAX_CANTIDAD);
                BigDecimal unitario = ex.unitPrice() != null ? ex.unitPrice() : SuppliesRules.precio(p.getPrice());
                if (CajaClinicaRules.cambiaPrecio(ex.unitPrice(), SuppliesRules.precio(p.getPrice()), null)) actor.require(BILLING, EDITAR);
                unitario = CajaRules.monto(unitario, "el precio de " + p.getName(), true);
                if (unitario.signum() == 0) continue;
                renglones.add(new SaleDtos.ItemRequest(p.getId(), null, cantidad, unitario, null, null, null));
                extras = extras.add(unitario.multiply(cantidad).setScale(2, RoundingMode.HALF_UP));
            }
            calculos.add(new Calculo(a, tipo, paquete, CajaRules.q(precio), CajaRules.q(descuento), CajaRules.q(servicio),
                    CajaRules.q(valorServicio), CajaRules.q(insumos), CajaRules.q(extras), renglones));
        }
        BigDecimal total = CajaRules.q(calculos.stream().map(Calculo::total).reduce(BigDecimal.ZERO, BigDecimal::add));

        // Saldo a favor: lo que se aplica a cada cita y los renglones que quedan para la factura.
        List<BigDecimal> creditos = aplicarSaldo(companyId, req.creditAmount(), calculos);
        List<SaleDtos.ItemRequest> renglones = new ArrayList<>();
        for (int i = 0; i < calculos.size(); i++) {
            Saldo s = descontar(calculos.get(i).renglones(), creditos.get(i));
            renglones.addAll(s.renglones());
            creditos.set(i, s.aplicado());
        }
        BigDecimal credito = CajaRules.q(creditos.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal facturar = total.subtract(credito);

        // A quién se factura.
        CajaClinicaDtos.BillTo factura;
        if (Boolean.TRUE.equals(req.finalConsumer())) {
            factura = CajaClinicaRules.cf();
        } else if (req.billToClientId() != null) {
            Client c = clients.findByIdAndCompanyId(req.billToClientId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Cliente " + req.billToClientId() + " no encontrado"));
            factura = new CajaClinicaDtos.BillTo(c.getId(), c.getName(), c.getNit(), "otro");
        } else {
            factura = CajaClinicaRules.porDefecto(opciones(citas), settings.billing().billToDefault());
        }

        String pago = null;
        SaleDtos.Response venta = null;
        if (facturar.signum() > 0) {
            CashRegister caja = turno(actor);
            if (caja == null) {
                throw new IllegalStateException("Para cobrar abre tu turno de caja.");
            }
            // Pago dividido (2c): SaleService valida que las formas sumen lo que
            // se factura y deja «mixto» si son varias.
            boolean dividido = req.payments() != null && !req.payments().isEmpty();
            venta = saleService.createInterna(new SaleDtos.Request(null, "FACT", null, null, null, factura.clientId(), null,
                    actor.userId(), caja.getId(), dividido ? null : CajaRules.pago(req.paymentMethod()), "paid", false,
                    null, null, null, renglones, dividido ? req.payments() : null, null, null, null), SaleOrigin.SALUD);
            pago = venta.paymentMethod();
        }

        Instant ahora = Instant.now();
        ChargeGroup g = new ChargeGroup();
        g.setCompanyId(companyId);
        g.setSaleId(venta == null ? null : venta.id());
        g.setBillToClientId(factura.clientId());
        g.setBillToName(factura.name().length() > 150 ? factura.name().substring(0, 150) : factura.name());
        g.setTotal(total);
        g.setCreditAmount(credito);
        g.setPaymentMethod(pago != null ? pago : credito.signum() > 0 ? CajaRules.ANTICIPO : null);
        g.setNotes(blank(req.notes()));
        g.setCreatedBy(actor.userId());
        g.setCreatedAt(ahora);
        g = groups.save(g);

        List<CajaDtos.ChargeView> vistas = new ArrayList<>();
        for (int i = 0; i < calculos.size(); i++) {
            Calculo k = calculos.get(i);
            Appointment a = k.cita();
            BigDecimal deSaldo = creditos.get(i);
            BigDecimal enCaja = CajaRules.q(k.total()).subtract(deSaldo);
            if (k.paquete() != null) {
                CajaRules.consumir(k.paquete());
                patientPackages.update(k.paquete());
            }
            Charge c = new Charge();
            c.setCompanyId(a.getCompanyId());
            c.setAppointmentId(a.getId());
            c.setPatientId(a.getPatientId());
            c.setTypeId(a.getTypeId());
            c.setProfessionalId(a.getProfessionalId());
            c.setStatus(CajaRules.VIGENTE);
            c.setCreatedBy(actor.userId());
            c.setCreatedAt(ahora);
            c.setMethod(k.paquete() != null ? CajaRules.PAQUETE
                    : deSaldo.signum() > 0 ? (enCaja.signum() > 0 ? CajaRules.MIXTO : CajaRules.ANTICIPO) : CajaRules.VENTA);
            c.setPrice(k.precio());
            c.setDiscount(k.descuento());
            c.setTotal(CajaRules.q(k.total()));
            c.setCreditAmount(deSaldo);
            c.setCashAmount(enCaja);
            c.setServiceValue(k.valorServicio());
            c.setSuppliesAmount(k.insumos());
            c.setExtrasAmount(k.extras());
            c.setPaymentMethod(enCaja.signum() > 0 ? pago : null);
            c.setSaleId(enCaja.signum() > 0 && venta != null ? venta.id() : null);
            c.setPatientPackageId(k.paquete() == null ? null : k.paquete().getId());
            c.setGroupId(g.getId());
            c.setNotes(blank(req.notes()));
            Charge guardado = charges.save(c);
            if (deSaldo.signum() > 0) {
                SaludCredit m = new SaludCredit();
                m.setCompanyId(companyId);
                m.setPatientId(a.getPatientId());
                m.setKind(CajaRules.CR_APLICADO);
                m.setAmount(deSaldo.negate());
                m.setChargeId(guardado.getId());
                m.setNotes("Aplicado en la Caja de la clínica a la cita del " + AgendaRules.fechaLarga(a.getStartsAt()));
                m.setCreatedBy(actor.userId());
                m.setCreatedAt(ahora);
                credits.save(m);
            }
            vistas.add(SaludBillingService.toView(guardado, k.tipo().getName(), a.getStartsAt(),
                    venta == null ? null : venta.docNumber(), k.paquete() == null ? null : k.paquete().getName()));
        }
        // salud_v_appointments lee el cobro: sin flush la agenda lo vería tarde.
        charges.flush();
        return new CajaClinicaDtos.GroupResult(g.getId(), g.getSaleId(), venta == null ? null : venta.docNumber(),
                total, g.getBillToName(), g.getPaymentMethod(), vistas,
                venta == null || venta.payments() == null ? List.of() : venta.payments(), credito);
    }

    /**
     * Cuánto saldo a favor va a cada cita. Bloquea a los pacientes para que
     * dos cobros a la vez no gasten el mismo saldo.
     */
    private List<BigDecimal> aplicarSaldo(Long companyId, @Nullable BigDecimal pedido, List<Calculo> calculos) {
        BigDecimal monto = CajaRules.monto(CajaRules.cero(pedido), "el saldo a favor", true);
        if (monto.signum() == 0) return new ArrayList<>(Collections.nCopies(calculos.size(), BigDecimal.ZERO));
        List<Long> pacientes = calculos.stream().map(k -> k.cita().getPatientId()).toList();
        List<Long> distintos = pacientes.stream().distinct().sorted().toList();
        credits.bloquear(companyId, distintos);
        Map<Long, BigDecimal> saldos = new HashMap<>();
        for (Long p : distintos) saldos.put(p, CajaRules.cero(credits.balance(p, companyId)));
        return new ArrayList<>(CajaClinicaRules.repartirSaldo(monto, pacientes,
                calculos.stream().map(k -> CajaRules.q(k.total())).toList(), saldos));
    }

    private record Saldo(List<SaleDtos.ItemRequest> renglones, BigDecimal aplicado) {}

    /**
     * Descuenta el saldo de los renglones de una cita (origen «anticipo»). Un
     * renglón que queda en cero no va a la factura. Lo aplicado puede quedar
     * un centavo abajo de lo pedido si los renglones tienen fracciones.
     */
    private static Saldo descontar(List<SaleDtos.ItemRequest> renglones, BigDecimal credito) {
        if (credito.signum() == 0) return new Saldo(renglones, BigDecimal.ZERO);
        List<BigDecimal> brutos = renglones.stream()
                .map(r -> r.unitPrice().multiply(r.quantity()).setScale(2, RoundingMode.HALF_UP)).toList();
        List<BigDecimal> descuentos = renglones.stream().map(r -> CajaRules.cero(r.discount())).toList();
        List<BigDecimal> tomas = CajaClinicaRules.descontarSaldo(credito, brutos, descuentos);
        List<SaleDtos.ItemRequest> out = new ArrayList<>();
        BigDecimal aplicado = BigDecimal.ZERO;
        for (int j = 0; j < renglones.size(); j++) {
            SaleDtos.ItemRequest r = renglones.get(j);
            BigDecimal toma = tomas.get(j);
            if (toma.signum() == 0) {
                out.add(r);
                continue;
            }
            aplicado = aplicado.add(toma);
            BigDecimal descuento = descuentos.get(j).add(toma);
            if (brutos.get(j).subtract(descuento).signum() <= 0) continue;
            out.add(new SaleDtos.ItemRequest(r.productId(), r.concept(), r.quantity(), r.unitPrice(), descuento,
                    CajaClinicaRules.ORIGEN_ANTICIPO, null));
        }
        return new Saldo(out, CajaRules.q(aplicado));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    /** Las citas pedidas, sin repetir, todas cobrables y sin cobro vigente. */
    private List<Appointment> citas(List<Long> ids) {
        Set<Long> unicos = new LinkedHashSet<>(ids);
        if (unicos.size() != ids.size()) throw new IllegalStateException("Una cita viene repetida.");
        List<Appointment> out = new ArrayList<>();
        for (Long id : unicos) {
            Appointment a = appointments.findByIdAndCompanyId(id, tenant.getCompanyId())
                    .orElseThrow(() -> new ResourceNotFoundException("Cita " + id + " no encontrada"));
            if (CajaRules.NO_COBRABLES.contains(a.getStatus())) {
                throw new IllegalStateException("La cita del " + AgendaRules.fechaLarga(a.getStartsAt()) + " está «"
                        + a.getStatus().replace('_', ' ') + "»: no se cobra.");
            }
            charges.findByAppointmentIdAndStatus(a.getId(), CajaRules.VIGENTE).ifPresent(c -> {
                throw new IllegalStateException("La cita del " + AgendaRules.fechaLarga(a.getStartsAt())
                        + " ya está cobrada. Para cobrarla de otra forma, anula el cobro primero.");
            });
            out.add(a);
        }
        return out;
    }

    private static String estadoInsumos(Appointment a) {
        return a.getSuppliesStatus() == null ? SaludSuppliesService.PENDIENTE : a.getSuppliesStatus();
    }

    /** Los insumos registrados de la cita, con su precio (solo con la lista cerrada con renglones). */
    private List<CajaClinicaDtos.SupplyLine> insumos(Appointment a) {
        if (!SaludSuppliesService.REGISTRADOS.equals(a.getSuppliesStatus())) return List.of();
        List<AppointmentSupply> lista = supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), a.getCompanyId());
        Set<Long> ids = lista.stream().map(AppointmentSupply::getProductId).collect(Collectors.toSet());
        Map<Long, Product> prods = ids.isEmpty() ? Map.of() : products.findByCompanyIdAndIdIn(a.getCompanyId(), ids).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        return lista.stream().map(s -> {
            Product p = prods.get(s.getProductId());
            return new CajaClinicaDtos.SupplyLine(s.getProductId(), p == null ? "Insumo " + s.getProductId() : p.getName(),
                    p == null ? null : p.getUnit(), s.getQuantity(), s.getUnitPrice(),
                    s.getUnitPrice().multiply(s.getQuantity()).setScale(2, RoundingMode.HALF_UP));
        }).toList();
    }

    /** Responsables de pago y pacientes de las citas, sin repetir; al final, consumidor final. */
    private List<CajaClinicaDtos.BillTo> opciones(List<Appointment> citas) {
        List<CajaClinicaDtos.BillTo> out = new ArrayList<>();
        Set<Long> vistos = new HashSet<>();
        for (Appointment a : citas) {
            if (!vistos.add(a.getPatientId())) continue;
            for (PatientGuardian g : guardians.findByPatientIdOrderById(a.getPatientId())) {
                if (!g.isPayer()) continue;
                clients.findByIdAndCompanyId(g.getClientId(), a.getCompanyId()).ifPresent(c ->
                        CajaClinicaRules.agregar(out, new CajaClinicaDtos.BillTo(c.getId(), c.getName(), c.getNit(), "responsable")));
            }
        }
        for (Appointment a : citas) {
            clients.findByIdAndCompanyId(a.getPatientId(), a.getCompanyId()).ifPresent(c ->
                    CajaClinicaRules.agregar(out, new CajaClinicaDtos.BillTo(c.getId(), c.getName(), c.getNit(), "paciente")));
        }
        out.add(CajaClinicaRules.cf());
        return out;
    }

    /** El primer responsable de pago del paciente, para la cola. */
    private @Nullable CajaClinicaDtos.BillTo responsable(Long patientId) {
        for (PatientGuardian g : guardians.findByPatientIdOrderById(patientId)) {
            if (!g.isPayer()) continue;
            Client c = clients.findByIdAndCompanyId(g.getClientId(), tenant.getCompanyId()).orElse(null);
            if (c != null) return new CajaClinicaDtos.BillTo(c.getId(), c.getName(), c.getNit(), "responsable");
        }
        return null;
    }

    private String nombrePaciente(Long patientId) {
        return clients.findByIdAndCompanyId(patientId, tenant.getCompanyId()).map(Client::getName).orElse("");
    }

    private AppointmentType tipo(Long id) {
        return types.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Tipo de cita " + id + " no encontrado"));
    }

    /** El turno de caja abierto de quien cobra. */
    private @Nullable CashRegister turno(SaludAccess.Actor actor) {
        if (actor.userId() == null) return null;
        return registers.findByCompanyIdAndUserIdAndStatus(tenant.getCompanyId(), actor.userId(), "open").orElse(null);
    }

    private static @Nullable String blank(@Nullable String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
