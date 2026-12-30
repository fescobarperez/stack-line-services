package com.erp_maya.partner.service;

import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.domain.ClientBalance;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.partner.dto.ClientDtos;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.pricing.domain.PriceList;
import com.erp_maya.pricing.repository.PriceListRepository;
import com.erp_maya.pricing.service.PriceService;
import com.erp_maya.security.permission.RolePermissions;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Singleton
public class ClientService {

    /** `blocked` no deja venderle: ver {@link ClientCreditPolicy}. */
    static final Set<String> ESTADOS = Set.of("active", "inactive", ClientCreditPolicy.BLOQUEADO);

    private final ClientRepository repository;
    /** El permiso de cambiar la lista de precios de un cliente. No basta con editar clientes: rebaja todo lo que compre. */
    static final List<String> CAMBIA_LISTA = List.of("pricelists|editar");

    private final ClientBalanceRepository balances;
    private final PriceListRepository priceLists;
    private final PriceService prices;
    private final TenantContext tenant;

    public ClientService(ClientRepository repository, ClientBalanceRepository balances, PriceListRepository priceLists,
                         PriceService prices, TenantContext tenant) {
        this.repository = repository;
        this.balances = balances;
        this.priceLists = priceLists;
        this.prices = prices;
        this.tenant = tenant;
    }

    @Transactional
    public Page<ClientDtos.Response> list(String search, Pageable pageable) {
        Long companyId = tenant.getCompanyId();
        Page<Client> page;
        if (search == null || search.isBlank()) {
            page = repository.findByCompanyIdOrderByIdAsc(companyId, pageable);
        } else {
            Patrones p = patronesBusqueda(search);
            // Antes buscaba solo por nombre: teclear el NIT en el POS nunca
            // encontraba al cliente aunque estuviera registrado.
            page = p.nit() == null
                    ? repository.findByCompanyIdAndNameContainsIgnoreCaseOrderByIdAsc(companyId, search.trim(), pageable)
                    : repository.buscarPorNombreONit(companyId, p.nombre(), p.nit(), pageable);
        }
        Map<Long, BigDecimal> saldos = balanceMap(companyId);
        Map<Long, ClientDtos.PriceListRef> listas = page.getContent().stream().allMatch(c -> c.getPriceListId() == null) ? Map.of()
                : priceLists.findByCompanyIdOrderByName(companyId).stream().collect(Collectors.toMap(PriceList::getId, this::ref));
        return page.map(c -> toResponse(c, saldos.get(c.getId()), c.getPriceListId() == null ? null : listas.get(c.getPriceListId())));
    }

    /** Patrones LIKE de la búsqueda. {@code nit} es null si lo escrito no puede ser un NIT. */
    record Patrones(String nombre, String nit) {}

    /**
     * El nombre se busca en minúsculas. El NIT, sin guiones, espacios, puntos
     * ni diagonales y en mayúsculas (por la K), y solo si lo escrito tiene
     * algún dígito: buscar «Juan» no tiene por qué mirar los NIT.
     */
    static Patrones patronesBusqueda(String search) {
        String texto = search.trim();
        String nombre = "%" + texto.toLowerCase(java.util.Locale.ROOT) + "%";
        String nit = texto.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s\\-./]", "");
        boolean puedeSerNit = !nit.isEmpty() && nit.chars().anyMatch(Character::isDigit);
        return new Patrones(nombre, puedeSerNit ? "%" + nit + "%" : null);
    }

    /** Busca por NIT. Devuelve vacío si no hay: el llamador decide si lo crea. */
    @Transactional
    public java.util.Optional<ClientDtos.Response> findByNit(String nit) {
        String n = normalizarNit(nit);
        if (n == null) return java.util.Optional.empty();
        return repository.conNit(tenant.getCompanyId(), n).stream().findFirst().map(this::withBalance);
    }

    /**
     * El NIT como se compara: sin guiones, espacios, puntos ni diagonales y en
     * mayúsculas (por la K). Null si no identifica a nadie: vacío o CF.
     */
    public static @Nullable String normalizarNit(@Nullable String nit) {
        if (nit == null) return null;
        String n = nit.toUpperCase(Locale.ROOT).replaceAll("[\\s\\-./]", "");
        return n.isEmpty() || n.equals("CF") ? null : n;
    }

    /** Dígitos con los que se compara un teléfono (el número local en Guatemala). */
    private static final int DIGITOS_TELEFONO = 8;

    /**
     * Busca por teléfono ignorando formato y código de país. Vacío si no hay
     * ninguno o si hay más de uno con ese número: identificar a la persona
     * equivocada es peor que preguntarle quién es.
     */
    @Transactional
    public java.util.Optional<ClientDtos.Response> findByPhone(String phone) {
        String digitos = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (digitos.length() < DIGITOS_TELEFONO) return java.util.Optional.empty();
        String ultimos = digitos.substring(digitos.length() - DIGITOS_TELEFONO);
        var encontrados = repository.findByCompanyIdAndPhoneDigits(tenant.getCompanyId(), ultimos, DIGITOS_TELEFONO);
        return encontrados.size() == 1
                ? java.util.Optional.of(withBalance(encontrados.get(0)))
                : java.util.Optional.empty();
    }

    @Transactional
    public ClientDtos.Response get(Long id) {
        return withBalance(find(id));
    }

    @Transactional
    public ClientDtos.Response create(ClientDtos.Request req, Set<String> permisos) {
        return crear(req, true, permisos);
    }

    /**
     * El cliente de un paciente: puede llevar el NIT de quien paga (la madre de
     * tres hermanos), así que aquí repetirlo no es un error.
     */
    @Transactional
    public ClientDtos.Response createForPatient(ClientDtos.Request req) {
        return crear(req, false, Set.of());
    }

    private ClientDtos.Response crear(ClientDtos.Request req, boolean nitUnico, Set<String> permisos) {
        if (nitUnico) exigirNitLibre(req.nit(), null);
        Client c = new Client();
        c.setCompanyId(tenant.getCompanyId());
        apply(c, req);
        cambiarLista(c, req.priceListId(), permisos);
        return withBalance(repository.save(c));
    }

    @Transactional
    public ClientDtos.Response update(Long id, ClientDtos.Request req, Set<String> permisos) {
        return actualizar(id, req, true, permisos);
    }

    /** Ver {@link #createForPatient}. */
    @Transactional
    public ClientDtos.Response updateForPatient(Long id, ClientDtos.Request req) {
        return actualizar(id, req, false, Set.of());
    }

    private ClientDtos.Response actualizar(Long id, ClientDtos.Request req, boolean nitUnico, Set<String> permisos) {
        Client c = find(id);
        // Solo si cambia: los que ya estaban repetidos se tienen que poder editar.
        String nuevo = normalizarNit(req.nit());
        if (nitUnico && !Objects.equals(nuevo, normalizarNit(c.getNit()))) exigirNitLibre(req.nit(), id);
        apply(c, req);
        cambiarLista(c, req.priceListId(), permisos);
        return withBalance(repository.update(c));
    }

    /** Nulo la conserva y 0 la quita (ver ClientDtos.Request). */
    private void cambiarLista(Client c, @Nullable Long pedida, Set<String> permisos) {
        if (pedida == null) return;
        Long nueva = pedida == 0 ? null : pedida;
        if (Objects.equals(nueva, c.getPriceListId())) return;
        if (!RolePermissions.allows(permisos, CAMBIA_LISTA)) {
            throw new IllegalStateException("Para cambiar la lista de precios de un cliente hace falta permiso de modificar en Listas de precios.");
        }
        if (nueva != null && priceLists.findByIdAndCompanyId(nueva, c.getCompanyId()).isEmpty()) {
            throw new ResourceNotFoundException("Lista de precios " + nueva + " no encontrada");
        }
        c.setPriceListId(nueva);
    }

    /** Dos fichas con el mismo NIT parten en dos el saldo y las compras de la misma persona. */
    private void exigirNitLibre(@Nullable String nit, @Nullable Long propio) {
        String n = normalizarNit(nit);
        if (n == null) return;
        repository.conNit(tenant.getCompanyId(), n).stream()
                .filter(c -> !c.getId().equals(propio)).findFirst()
                .ifPresent(c -> {
                    throw new IllegalStateException("Ya hay un cliente con el NIT " + nit.trim() + ": " + c.getName() + ".");
                });
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(find(id));
    }

    /** Copia el request al cliente. Package-private y estático para probarlo sin base. */
    static void apply(Client c, ClientDtos.Request req) {
        c.setName(req.name());
        c.setNit(req.nit());
        c.setClientType(primero(req.clientType(), c.getClientType(), "CF"));
        c.setAddress(req.address());
        c.setPhone(req.phone());
        c.setEmail(req.email());
        // Lo que no viene se conserva (ver ClientDtos.Request).
        c.setCreditLimit(primero(req.creditLimit(), c.getCreditLimit(), BigDecimal.ZERO));
        c.setPaymentTerms(primero(req.paymentTerms(), c.getPaymentTerms(), 0));
        // El saldo inicial solo cambia si viene en el request. Antes, editar un
        // cliente sin mandarlo (la pantalla de Clientes no lo envía) lo dejaba
        // en cero y descuadraba su saldo por cobrar (ver la 046).
        if (req.openingBalance() != null) {
            c.setOpeningBalance(req.openingBalance());
        } else if (c.getOpeningBalance() == null) {
            c.setOpeningBalance(BigDecimal.ZERO);
        }
        String estado = primero(req.status(), c.getStatus(), "active");
        if (!ESTADOS.contains(estado)) {
            throw new IllegalStateException("Estado de cliente no reconocido: " + estado);
        }
        c.setStatus(estado);
        if (req.notes() != null) c.setNotes(req.notes().isBlank() ? null : req.notes().trim());
        if (req.birthDate() != null) c.setBirthDate(fecha(req.birthDate()));
    }

    private static <T> T primero(@Nullable T pedido, @Nullable T actual, T porDefecto) {
        return pedido != null ? pedido : actual != null ? actual : porDefecto;
    }

    private static @Nullable LocalDate fecha(String texto) {
        if (texto.isBlank()) return null;
        LocalDate d;
        try {
            d = LocalDate.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("La fecha de nacimiento no es válida: " + texto);
        }
        if (d.isAfter(LocalDate.now())) throw new IllegalStateException("La fecha de nacimiento no puede ser futura.");
        return d;
    }

    private Client find(Long id) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cliente " + id + " no encontrado"));
    }

    /**
     * El saldo no vive en el cliente: se deriva de ventas a crédito y abonos
     * (ver la 046). Se pasa aparte para no obligar a una consulta por fila.
     */
    private static ClientDtos.Response toResponse(Client c, BigDecimal balance, @Nullable ClientDtos.PriceListRef lista) {
        return new ClientDtos.Response(c.getId(), c.getName(), c.getNit(), c.getClientType(),
                c.getAddress(), c.getPhone(), c.getEmail(), c.getCreditLimit(),
                c.getPaymentTerms(), balance != null ? balance : BigDecimal.ZERO,
                c.getOpeningBalance(), c.getStatus(), c.getNotes(), c.getBirthDate(), c.getCreatedAt(), lista);
    }

    private ClientDtos.Response withBalance(Client c) {
        return toResponse(c, balances.findById(c.getId())
                .map(ClientBalance::getBalance).orElse(BigDecimal.ZERO),
                c.getPriceListId() == null ? null
                        : priceLists.findByIdAndCompanyId(c.getPriceListId(), c.getCompanyId()).map(this::ref).orElse(null));
    }

    private ClientDtos.PriceListRef ref(PriceList l) {
        return new ClientDtos.PriceListRef(l.getId(), l.getName(), prices.aplica(l));
    }

    private Map<Long, BigDecimal> balanceMap(Long companyId) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (ClientBalance b : balances.findByCompanyId(companyId)) {
            m.put(b.getClientId(), b.getBalance());
        }
        return m;
    }
}
