package com.erp_maya.partner.service;

import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.domain.ClientBalance;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.partner.dto.ClientDtos;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

@Singleton
public class ClientService {

    private final ClientRepository repository;
    private final ClientBalanceRepository balances;
    private final TenantContext tenant;

    public ClientService(ClientRepository repository, ClientBalanceRepository balances,
                         TenantContext tenant) {
        this.repository = repository;
        this.balances = balances;
        this.tenant = tenant;
    }

    @Transactional
    public Page<ClientDtos.Response> list(String search, Pageable pageable) {
        Long companyId = tenant.getCompanyId();
        Page<Client> page;
        if (search == null || search.isBlank()) {
            page = repository.findByCompanyId(companyId, pageable);
        } else {
            Patrones p = patronesBusqueda(search);
            // Antes buscaba solo por nombre: teclear el NIT en el POS nunca
            // encontraba al cliente aunque estuviera registrado.
            page = p.nit() == null
                    ? repository.findByCompanyIdAndNameContainsIgnoreCase(companyId, search.trim(), pageable)
                    : repository.buscarPorNombreONit(companyId, p.nombre(), p.nit(), pageable);
        }
        Map<Long, BigDecimal> saldos = balanceMap(companyId);
        return page.map(c -> toResponse(c, saldos.get(c.getId())));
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
        if (nit == null || nit.isBlank()) return java.util.Optional.empty();
        return repository.findByCompanyIdAndNit(tenant.getCompanyId(), nit.trim())
                .map(this::withBalance);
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
    public ClientDtos.Response create(ClientDtos.Request req) {
        Client c = new Client();
        c.setCompanyId(tenant.getCompanyId());
        apply(c, req);
        return withBalance(repository.save(c));
    }

    @Transactional
    public ClientDtos.Response update(Long id, ClientDtos.Request req) {
        Client c = find(id);
        apply(c, req);
        return withBalance(repository.update(c));
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(find(id));
    }

    /** Copia el request al cliente. Package-private y estático para probarlo sin base. */
    static void apply(Client c, ClientDtos.Request req) {
        c.setName(req.name());
        c.setNit(req.nit());
        c.setClientType(req.clientType() != null ? req.clientType() : "CF");
        c.setAddress(req.address());
        c.setPhone(req.phone());
        c.setEmail(req.email());
        c.setCreditLimit(req.creditLimit() != null ? req.creditLimit() : BigDecimal.ZERO);
        c.setPaymentTerms(req.paymentTerms() != null ? req.paymentTerms() : 0);
        // El saldo inicial solo cambia si viene en el request. Antes, editar un
        // cliente sin mandarlo (la pantalla de Clientes no lo envía) lo dejaba
        // en cero y descuadraba su saldo por cobrar (ver la 046).
        if (req.openingBalance() != null) {
            c.setOpeningBalance(req.openingBalance());
        } else if (c.getOpeningBalance() == null) {
            c.setOpeningBalance(BigDecimal.ZERO);
        }
        c.setStatus(req.status() != null ? req.status() : "active");
    }

    private Client find(Long id) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cliente " + id + " no encontrado"));
    }

    /**
     * El saldo no vive en el cliente: se deriva de ventas a crédito y abonos
     * (ver la 046). Se pasa aparte para no obligar a una consulta por fila.
     */
    private static ClientDtos.Response toResponse(Client c, BigDecimal balance) {
        return new ClientDtos.Response(c.getId(), c.getName(), c.getNit(), c.getClientType(),
                c.getAddress(), c.getPhone(), c.getEmail(), c.getCreditLimit(),
                c.getPaymentTerms(), balance != null ? balance : BigDecimal.ZERO,
                c.getOpeningBalance(), c.getStatus());
    }

    private ClientDtos.Response withBalance(Client c) {
        return toResponse(c, balances.findById(c.getId())
                .map(ClientBalance::getBalance).orElse(BigDecimal.ZERO));
    }

    private Map<Long, BigDecimal> balanceMap(Long companyId) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (ClientBalance b : balances.findByCompanyId(companyId)) {
            m.put(b.getClientId(), b.getBalance());
        }
        return m;
    }
}
