package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.dto.CategoryRequest;
import com.erp_maya.catalog.dto.CategoryResponse;
import com.erp_maya.catalog.repository.CategoryRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/** Lógica de negocio de categorías. Todo queda acotado al inquilino actual. */
@Singleton
public class CategoryService {

    private static final Pattern COLOR = Pattern.compile("#[0-9A-F]{6}");

    private final CategoryRepository repository;
    private final ProductSearch search;
    private final TenantContext tenant;

    public CategoryService(CategoryRepository repository, ProductSearch search, TenantContext tenant) {
        this.search = search;
        this.repository = repository;
        this.tenant = tenant;
    }

    @Transactional
    public List<CategoryResponse> list() {
        return repository.findByCompanyId(tenant.getCompanyId())
                .stream().map(CategoryService::toResponse).toList();
    }

    @Transactional
    public CategoryResponse get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public CategoryResponse create(CategoryRequest req) {
        Category c = new Category();
        c.setCompanyId(tenant.getCompanyId());
        c.setName(req.name());
        c.setIcon(req.icon());
        c.setColor(color(req.color()));
        c.setParentId(resolveParentId(req.parentId(), null));
        return toResponse(repository.save(c));
    }

    @Transactional
    public CategoryResponse update(Long id, CategoryRequest req) {
        Category c = find(id);
        String nombre = c.getName();
        Long padre = c.getParentId();
        c.setName(req.name());
        c.setIcon(req.icon());
        c.setColor(color(req.color()));
        c.setParentId(resolveParentId(req.parentId(), id));
        Category guardada = repository.update(c);
        // Sus productos se buscan también por el nombre de la categoría y el de las de arriba.
        if (!Objects.equals(nombre, c.getName()) || !Objects.equals(padre, c.getParentId())) search.refreshCategory(id);
        return toResponse(guardada);
    }

    @Transactional
    public CategoryResponse copy(Long id) {
        Category source = find(id);
        Category copy = copyNode(source, source.getParentId(), source.getName() + " (copia)");
        return toResponse(copy);
    }

    private Category copyNode(Category source, Long parentId, String name) {
        Category copy = new Category();
        copy.setCompanyId(tenant.getCompanyId());
        copy.setName(name);
        copy.setIcon(source.getIcon());
        copy.setColor(source.getColor());
        copy.setParentId(parentId);
        Category saved = repository.save(copy);
        List<Category> children = repository.findByCompanyIdAndParentId(tenant.getCompanyId(), source.getId());
        for (Category child : children) {
            copyNode(child, saved.getId(), child.getName());
        }
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(find(id));
    }

    private Long resolveParentId(Long parentId, Long categoryId) {
        if (parentId == null) return null;
        if (categoryId != null && parentId.equals(categoryId)) {
            throw new IllegalStateException("Una categoría no puede ser su propia subcategoría");
        }
        Category parent = find(parentId);
        Long cursor = parent.getParentId();
        while (cursor != null) {
            if (categoryId != null && cursor.equals(categoryId)) {
                throw new IllegalStateException("No puedes mover una categoría dentro de una subcategoría propia");
            }
            cursor = find(cursor).getParentId();
        }
        return parent.getId();
    }

    /**
     * El color llega del selector como #RRGGBB. Vacío = sin color; cualquier
     * otra cosa se rechaza (409) para no guardar algo que el front no sabe pintar.
     */
    static String color(String valor) {
        if (valor == null || valor.isBlank()) return null;
        String hex = valor.trim().toUpperCase(Locale.ROOT);
        if (!COLOR.matcher(hex).matches()) {
            throw new IllegalStateException("El color de la categoría debe ser un hexadecimal como #1E88E5");
        }
        return hex;
    }

    private Category find(Long id) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Categoría " + id + " no encontrada"));
    }

    private static CategoryResponse toResponse(Category c) {
        return new CategoryResponse(c.getId(), c.getName(), c.getIcon(), c.getParentId(), c.getColor());
    }
}
