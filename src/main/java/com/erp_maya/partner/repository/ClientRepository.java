package com.erp_maya.partner.repository;

import com.erp_maya.partner.domain.Client;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.List;
import java.util.Optional;

@Repository
public interface ClientRepository extends JpaRepository<Client, Long> {

    Page<Client> findByCompanyIdOrderByIdAsc(Long companyId, Pageable pageable);

    Page<Client> findByCompanyIdAndNameContainsIgnoreCaseOrderByIdAsc(Long companyId, String name, Pageable pageable);

    Optional<Client> findByIdAndCompanyId(Long id, Long companyId);

    /**
     * Búsqueda del POS y de Clientes: por nombre o por NIT. El NIT se compara
     * sin guiones, espacios ni puntos, porque en la ficha puede estar como
     * "9116931-3" y el cajero lo teclea "91169313". Los patrones ya vienen
     * armados (ver {@code ClientService.patronesBusqueda}).
     */
    @Query(value = "SELECT c FROM Client c WHERE c.companyId = :companyId "
            + "AND (LOWER(c.name) LIKE :nombre "
            + "OR UPPER(REPLACE(REPLACE(REPLACE(COALESCE(c.nit, ''), '-', ''), ' ', ''), '.', '')) LIKE :nit) ORDER BY c.id",
           countQuery = "SELECT COUNT(c) FROM Client c WHERE c.companyId = :companyId "
            + "AND (LOWER(c.name) LIKE :nombre "
            + "OR UPPER(REPLACE(REPLACE(REPLACE(COALESCE(c.nit, ''), '-', ''), ' ', ''), '.', '')) LIKE :nit)")
    Page<Client> buscarPorNombreONit(Long companyId, String nombre, String nit, Pageable pageable);

    /**
     * Clientes con ese NIT, el más antiguo primero. Se compara sin guiones,
     * espacios, puntos ni diagonales: "9116931-3" y "91169313" son el mismo.
     * `nit` ya viene normalizado (ver {@code ClientService.normalizarNit}).
     */
    @Query("SELECT c FROM Client c WHERE c.companyId = :companyId "
            + "AND UPPER(REPLACE(REPLACE(REPLACE(REPLACE(COALESCE(c.nit, ''), '-', ''), ' ', ''), '.', ''), '/', '')) = :nit "
            + "ORDER BY c.id")
    List<Client> conNit(Long companyId, String nit);

    /**
     * Búsqueda por teléfono comparando solo dígitos y por el final: el número
     * llega como lo manda WhatsApp (50230063310) y en la ficha puede estar
     * como "3006-3310" o "+502 3006 3310". `ultimos` son los últimos dígitos
     * del número (8 en Guatemala). Devuelve hasta 2 para detectar ambigüedad.
     */
    @Query(value = "SELECT * FROM clients WHERE company_id = :companyId "
            + "AND right(regexp_replace(coalesce(phone, ''), '[^0-9]', '', 'g'), :largo) = :ultimos "
            + "ORDER BY id LIMIT 2",
           nativeQuery = true)
    List<Client> findByCompanyIdAndPhoneDigits(Long companyId, String ultimos, int largo);
}
