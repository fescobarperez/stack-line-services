package com.erp_maya.project.service;

import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.costcenter.domain.CostCenter;
import com.erp_maya.costcenter.repository.CostCenterRepository;
import com.erp_maya.inventory.domain.ProductStock;
import com.erp_maya.inventory.domain.StockLot;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.repository.ProductStockRepository;
import com.erp_maya.inventory.repository.StockMovementRepository;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.payable.repository.PurchaseInvoiceRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.domain.ProjectMaterial;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.repository.ProjectMaterialRepositories;
import com.erp_maya.project.repository.ProjectQuoteRepository;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.purchasing.repository.PurchaseOrderRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Los gastos de un proyecto: cuáles se borran, qué deja consumir material y qué deshace devolverlo. */
class ProjectCostRulesTest {

    private static final long PINO = 98L;
    private static final long BARNIZ = 99L;

    private final Project proyecto = proyecto();
    private final List<ProjectCost> gastos = new ArrayList<>();
    private final List<ProjectMaterial> plan = new ArrayList<>();
    private final Product pino = pino();
    private final Branch bodega = bodega();
    private final List<ProductStock> existencias = new ArrayList<>(List.of(existencia(null, "100")));
    private final List<StockMovement> kardex = new ArrayList<>();
    private final List<String> partidas = new ArrayList<>();

    @Test
    void elGastoRegistradoAManoSeBorra() {
        gastos.add(gasto(1L, "labor", null));
        servicio().deleteCost(4L, 1L);
        assertEquals(List.of(), gastos);
    }

    @Test
    void elQueVieneDeBodegaODeUnaFacturaNo() {
        gastos.add(gasto(1L, "material", 159L));
        gastos.add(gasto(2L, "purchase", 31L));

        assertEquals("Este gasto viene de una salida de bodega: para quitarlo, devuelve el material",
                assertThrows(IllegalStateException.class, () -> servicio().deleteCost(4L, 1L)).getMessage());
        assertEquals("Este gasto viene de una factura de proveedor: no se puede borrar desde el proyecto",
                assertThrows(IllegalStateException.class, () -> servicio().deleteCost(4L, 2L)).getMessage());
        assertEquals(2, gastos.size());
    }

    @Test
    void conElProyectoCerradoNoSeBorraNinguno() {
        gastos.add(gasto(1L, "labor", null));
        proyecto.setStatus("closed");
        assertEquals("El proyecto ya no está abierto: sus gastos no se pueden borrar",
                assertThrows(IllegalStateException.class, () -> servicio().deleteCost(4L, 1L)).getMessage());
        assertEquals(1, gastos.size());
    }

    @Test
    void consumirLoPlanificadoNoRestaDosVecesDelMargenProyectado() {
        plan.add(material(PINO, "6"));
        plan.add(material(BARNIZ, "5"));
        plan.add(material(PINO, "4"));
        assertEquals(0, servicio().get(4L).projectedMargin().compareTo(new BigDecimal("850")));   // 1000 − 15 × 10

        ProjectDtos.Response r = consumir("8");
        assertEquals(List.of("6", "0", "2"), plan.stream().map(m -> m.getQuantityConsumed().toPlainString()).toList());
        assertEquals(0, r.executed().compareTo(new BigDecimal("80")));
        assertEquals(0, r.projectedMargin().compareTo(new BigDecimal("850")));

        // Lo que pasa de lo planificado sí lo baja: 4 unidades, de las que 2 estaban en el plan.
        assertEquals(0, consumir("4").projectedMargin().compareTo(new BigDecimal("830")));
        assertEquals(List.of("6", "0", "4"), plan.stream().map(m -> m.getQuantityConsumed().toPlainString()).toList());
    }

    @Test
    void devolverloTodoDejaElProyectoYLaBodegaComoAntesDelConsumo() {
        plan.add(material(PINO, "6"));
        consumir("8");
        ProjectDtos.Response r = devolver(1L, "8");

        assertEquals(List.of(), r.costs());
        assertEquals(0, r.executed().signum());
        assertEquals(0, r.projectedMargin().compareTo(new BigDecimal("940")));   // 1000 − 6 × 10, de nuevo por gastar
        assertEquals(List.of("100"), saldos());
        assertEquals(List.of("project_consumption -8 PRY-4", "project_return 8 PRY-4"), movimientos());
        assertEquals(List.of("project_consumption 80.00", "project_return -80.00"), partidas);
    }

    @Test
    void devolverUnaParteDejaElRestoEnElProyecto() {
        plan.add(material(PINO, "3"));
        gastos.add(gasto(9L, "purchase", 1L));   // la factura 1, que no es el movimiento 1
        consumir("10");
        ProjectDtos.CostResponse antes = r(1L);
        assertEquals("10 de 10 unidad, Bodega Central", queda(antes));
        assertEquals("Tabla de pino × 10", antes.description());

        ProjectDtos.Response r = devolver(1L, "9");
        assertEquals("1 de 10 unidad, Bodega Central", queda(r(1L)));
        assertEquals(0, r(1L).amount().compareTo(BigDecimal.TEN));
        assertNull(r(9L).branchName());
        assertEquals(List.of("99"), saldos());
        assertEquals("project_return -90.00", partidas.getLast());
        // De las 10 solo 3 estaban en el plan: con una todavía en el proyecto, faltan 2 por gastar.
        assertEquals("1", plan.getFirst().getQuantityConsumed().stripTrailingZeros().toPlainString());
        assertEquals(0, r.margin().subtract(r.projectedMargin()).compareTo(new BigDecimal("20")));
    }

    @Test
    void loUltimoQueRegresaSeLlevaLosCentavosDelRedondeo() {
        pino.setAvgCost(new BigDecimal("0.333"));
        consumir("10");
        devolver(1L, "5");
        assertEquals(new BigDecimal("1.66"), gastos.getFirst().getAmount());
        assertEquals(0, devolver(1L, "5").executed().signum());
        assertEquals(List.of("project_consumption 3.33", "project_return -1.67", "project_return -1.66"), partidas);
    }

    @Test
    void regresaAlCostoConQueSalioAunqueElPromedioHayaCambiado() {
        consumir("10");
        pino.setAvgCost(new BigDecimal("20"));
        devolver(1L, "10");
        assertEquals(0, pino.getAvgCost().compareTo(new BigDecimal("19")));   // 90 a 20 y 10 a 10
        assertEquals("project_return -100.00", partidas.getLast());

        // Un consumo viejo no guardaba el costo en el kárdex: es el que se cargó al proyecto.
        consumir("10");
        kardex.getLast().setUnitCost(null);
        devolver(3L, "4");
        assertEquals(0, kardex.getLast().getUnitCost().compareTo(new BigDecimal("19")));
        assertEquals("project_return -76.00", partidas.getLast());
    }

    @Test
    void cadaLoteDejaSuGastoYRecibeLoSuyo() {
        pino.setLotControl("lot_expiry");
        existencias.clear();
        existencias.add(existencia(lote(2L, "B", LocalDate.now().plusDays(90)), "10"));
        existencias.add(existencia(lote(1L, "A", LocalDate.now().plusDays(30)), "6"));

        consumir("8");
        assertEquals(List.of("Tabla de pino × 6 · lote A", "Tabla de pino × 2 · lote B"),
                gastos.stream().map(ProjectCost::getDescription).toList());
        assertEquals(List.of("60.00", "20.00"), gastos.stream().map(g -> g.getAmount().toPlainString()).toList());
        assertEquals(List.of("project_consumption 80.00"), partidas);

        devolver(2L, "1");
        assertEquals(List.of("9", "0"), saldos());
        assertEquals("1 de 2 unidad, Bodega Central", queda(r(2L)));
        assertEquals("6 de 6 unidad, Bodega Central", queda(r(1L)));
    }

    @Test
    void noSeDevuelveLoQueNoQuedaNiLoQueNoSalioDeBodega() {
        gastos.add(gasto(9L, "labor", null));
        consumir("5");
        devolver(1L, "2");

        assertEquals("De este gasto quedan 3 por devolver y se piden 3.5", rechazo(1L, "3.5"));
        assertEquals("La cantidad debe ser mayor a cero", rechazo(1L, "0.0004"));
        assertEquals("Este gasto no salió de bodega: no tiene material que devolver", rechazo(9L, "1"));
        pino.setTracksStock(false);
        assertEquals("Tabla de pino ya no controla existencias: no se puede devolver a bodega.", rechazo(1L, "1"));
        proyecto.setStatus("closed");
        assertEquals("El proyecto ya no está abierto: su material no se puede devolver", rechazo(1L, "1"));
        assertEquals(List.of("97"), saldos());
        assertEquals(2, partidas.size());
    }

    @Test
    void elProyectoRecibeSuCentroDeCosto() {
        ProjectService servicio = servicio();
        servicio.setCostCenter(4L, 8L);
        assertEquals(8L, proyecto.getCostCenterId());
        assertThrows(ResourceNotFoundException.class, () -> servicio.setCostCenter(4L, 5L));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> servicio.setCostCenter(4L, 9L));
        assertEquals("El centro de costo C9 · Centro está desactivado.", e.getMessage());
        servicio.setCostCenter(4L, null);
        assertNull(proyecto.getCostCenterId());
        // La copia de un proyecto no hereda un centro desactivado.
        assertEquals(8L, servicio.activeCostCenter(8L));
        assertNull(servicio.activeCostCenter(9L));
        proyecto.setStatus("closed");
        assertThrows(IllegalStateException.class, () -> servicio.setCostCenter(4L, 8L));
    }

    @Test
    void laCopiaDeUnMaterialNaceSinConsumo() {
        ProjectMaterial original = material(PINO, "6");
        original.setQuantityConsumed(new BigDecimal("6"));
        plan.add(original);
        new ProjectMaterialService(proyectos(), null, materiales(), repo(ProductRepository.class, (m, a) -> Optional.empty()),
                null, null, null, tenant()).copyMaterial(4L, 1L);

        assertEquals(2, plan.size());
        assertEquals(new BigDecimal("6"), plan.get(1).getQuantityPlanned());
        assertEquals(BigDecimal.ZERO, plan.get(1).getQuantityConsumed());
    }

    private ProjectDtos.Response consumir(String cantidad) {
        return servicio().consumeMaterial(4L, new ProjectDtos.ConsumeRequest(PINO, 1L, new BigDecimal(cantidad), null, null, null), null);
    }

    private ProjectDtos.Response devolver(Long gasto, String cantidad) {
        return servicio().returnMaterial(4L, gasto, new BigDecimal(cantidad), null);
    }

    private String rechazo(Long gasto, String cantidad) {
        return assertThrows(IllegalStateException.class, () -> devolver(gasto, cantidad)).getMessage();
    }

    /** El gasto como lo recibe la pantalla. */
    private ProjectDtos.CostResponse r(Long gasto) {
        return servicio().get(4L).costs().stream().filter(x -> gasto.equals(x.id())).findFirst().orElseThrow();
    }

    private static String queda(ProjectDtos.CostResponse c) {
        return c.quantity().stripTrailingZeros().toPlainString() + " de "
                + c.quantity().add(c.returned()).stripTrailingZeros().toPlainString() + " " + c.unit() + ", " + c.branchName();
    }

    private List<String> saldos() {
        return existencias.stream().map(x -> x.getQuantity().stripTrailingZeros().toPlainString()).toList();
    }

    private List<String> movimientos() {
        return kardex.stream().map(m -> m.getMovementType() + " " + m.getQuantity().stripTrailingZeros().toPlainString()
                + " " + m.getRefId()).toList();
    }

    private ProjectService servicio() {
        StockService inventario = new StockService(
                repo(ProductStockRepository.class, (m, a) -> switch (m) {
                    case "findByCompanyIdAndProductIdAndBranchIdAndLocationIsNullAndBatch" ->
                            existencias.stream().filter(x -> x.getBatch().equals(a[3])).findFirst();
                    case "update" -> a[0];
                    default -> List.copyOf(existencias);
                }),
                repo(StockMovementRepository.class, (m, a) -> {
                    if (m.equals("porId")) return kardex.stream().filter(x -> ((Collection<?>) a[1]).contains(x.getId())).toList();
                    StockMovement nuevo = (StockMovement) a[0];
                    kardex.add(nuevo);
                    nuevo.setId((long) kardex.size());
                    return nuevo;
                }),
                null, null, null, repo(ProductRepository.class, (m, a) -> List.of()), null, null, null, null, tenant());
        PostingService contabilidad = new PostingService(null, null, null, null, null, null) {
            @Override public JournalEntry postCase(PostingCase caso, String tipo, Long id, LocalDate dia, String desc, String ref,
                                                   String tercero, Map<String, BigDecimal> montos, Long cuenta, Long centro) {
                assertEquals(PostingCase.PROYECTO_CONSUMO, caso);
                partidas.add(tipo + " " + montos.get("costo").toPlainString());
                return null;
            }
        };
        AuthorizationGate gate = new AuthorizationGate(null, null, null, null) {
            @Override public Long exigir(Operacion op, Long autorizacion, UnaryOperator<String> falta) { return null; }
        };
        return new ProjectService(proyectos(),
                repo(ProjectRepositories.Costs.class, (m, a) -> switch (m) {
                    case "save" -> {
                        ProjectCost nuevo = (ProjectCost) a[0];
                        if (nuevo.getId() == null) nuevo.setId(nuevo.getRefId());   // el mismo número que su movimiento
                        gastos.add(nuevo);
                        yield nuevo;
                    }
                    case "update" -> a[0];
                    case "delete" -> { gastos.remove(a[0]); yield null; }
                    case "lockFor" -> Optional.of(a[1]);
                    case "findByIdAndCompanyId" -> gastos.stream().filter(c -> a[0].equals(c.getId())).findFirst();
                    default -> List.copyOf(gastos);
                }),
                materiales(), null, vacio(ProjectQuoteRepository.class), null, null,
                repo(ClientRepository.class, (m, a) -> Optional.empty()), vacio(PaymentRepository.class),
                vacio(PurchaseOrderRepository.class), vacio(PurchaseInvoiceRepository.class), vacio(SaleRepository.class),
                repo(ProductRepository.class, (m, a) -> Optional.of(pino)),
                repo(BranchRepository.class, (m, a) -> Optional.of(bodega)),
                null, inventario, null, gate, contabilidad, null, centros(), new ProjectExpenseService(null, null, null, null, null), tenant());
    }

    private ProjectRepositories.Projects proyectos() {
        return repo(ProjectRepositories.Projects.class, (m, a) -> "update".equals(m) ? a[0] : Optional.of(proyecto));
    }

    /** El 8 está activo y el 9 no; no hay más. */
    private static CostCenterRepository centros() {
        return repo(CostCenterRepository.class, (m, a) -> Optional.of((Long) a[0]).filter(id -> id == 8L || id == 9L).map(id -> {
            CostCenter c = new CostCenter();
            c.setId(id);
            c.setCode("C" + id);
            c.setName("Centro");
            c.setActive(id == 8L);
            return c;
        }));
    }

    private ProjectMaterialRepositories.Materials materiales() {
        return repo(ProjectMaterialRepositories.Materials.class, (m, a) -> switch (m) {
            case "save" -> { plan.add((ProjectMaterial) a[0]); yield a[0]; }
            case "update" -> a[0];
            case "findByIdAndCompanyId" -> Optional.of(plan.get(0));
            default -> List.copyOf(plan);
        });
    }

    private static Project proyecto() {
        Project p = new Project();
        p.setId(4L);
        p.setCompanyId(7L);
        p.setCode("PRY-4");
        p.setStatus("open");
        p.setContractedAmount(new BigDecimal("1000"));
        return p;
    }

    private static Product pino() {
        Product p = new Product();
        p.setId(PINO);
        p.setName("Tabla de pino");
        p.setUnit("unidad");
        p.setItemType("raw_material");
        p.setTracksStock(true);
        p.setAvgCost(BigDecimal.TEN);
        return p;
    }

    private static Branch bodega() {
        Branch b = new Branch();
        b.setId(1L);
        b.setName("Bodega Central");
        return b;
    }

    private static StockLot lote(Long id, String codigo, LocalDate vence) {
        StockLot l = new StockLot();
        l.setId(id);
        l.setCode(codigo);
        l.setExpiry(vence);
        l.setStatus(StockLot.ACTIVO);
        return l;
    }

    private static ProductStock existencia(StockLot lote, String cantidad) {
        ProductStock s = new ProductStock();
        s.setLot(lote);
        s.setBatch(lote == null ? "" : lote.getCode());
        s.setExpiry(lote == null ? null : lote.getExpiry());
        s.setQuantity(new BigDecimal(cantidad));
        return s;
    }

    private static ProjectCost gasto(Long id, String origen, Long referencia) {
        ProjectCost c = new ProjectCost();
        c.setId(id);
        c.setProjectId(4L);
        c.setSource(origen);
        c.setRefId(referencia);
        c.setAmount(new BigDecimal("750"));
        return c;
    }

    private static ProjectMaterial material(long articulo, String cantidad) {
        ProjectMaterial m = new ProjectMaterial();
        m.setProjectId(4L);
        m.setProductId(articulo);
        m.setQuantityPlanned(new BigDecimal(cantidad));
        m.setUnitCostSnapshot(BigDecimal.TEN);
        return m;
    }

    private static TenantContext tenant() {
        TenantContext t = new TenantContext();
        t.setCompanyId(7L);
        return t;
    }

    private static <T> T vacio(Class<T> tipo) {
        return repo(tipo, (m, a) -> List.of());
    }

    private static <T> T repo(Class<T> tipo, java.util.function.BiFunction<String, Object[], Object> respuesta) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo},
                (p, m, a) -> respuesta.apply(m.getName(), a)));
    }
}
