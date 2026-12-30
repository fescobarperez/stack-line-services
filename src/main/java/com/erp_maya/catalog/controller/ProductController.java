package com.erp_maya.catalog.controller;

import com.erp_maya.catalog.dto.ProductCategoryRequest;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.dto.ProductReviewDtos;
import com.erp_maya.catalog.dto.ProductSummary;
import com.erp_maya.catalog.dto.ProductSupplierDtos;
import com.erp_maya.catalog.dto.SupplierPriceDtos;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.catalog.service.SupplierPriceService;
import com.erp_maya.ingestion.dto.SupplierCatalogItemDtos;
import com.erp_maya.ingestion.service.SupplierCatalogItemService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import jakarta.validation.Valid;

import java.util.List;

@Controller("/api/products")
public class ProductController {

    private final ProductService service;
    private final SupplierPriceService prices;
    private final SupplierCatalogItemService sources;

    public ProductController(ProductService service, SupplierPriceService prices,
                              SupplierCatalogItemService sources) {
        this.service = service;
        this.prices = prices;
        this.sources = sources;
    }

    /**
     * `review=pending` devuelve solo los propuestos por el asistente sin
     * revisar; sin él, el catálogo normal (sin esos). `stock` = ok · low · out.
     * `sort` = sku · name · category · itemType · cost · price · margin · stock ·
     * minStock · lotControl · unit · purchaseUnit, con `,desc` para lo contrario.
     */
    @Get
    public Page<ProductResponse> list(@Nullable @QueryValue String search,
                                      @Nullable @QueryValue String itemType,
                                      @Nullable @QueryValue String review,
                                      @Nullable @QueryValue Long categoryId,
                                      @Nullable @QueryValue String stock,
                                      Pageable pageable) {
        return service.list(search, itemType, review, categoryId, stock, pageable);
    }

    /** Cuántos son y cuánto vale lo que hay de ellos, con los mismos filtros de la lista. */
    @Get("/summary")
    public ProductSummary summary(@Nullable @QueryValue String search, @Nullable @QueryValue String itemType,
                                  @Nullable @QueryValue Long categoryId, @Nullable @QueryValue String stock) {
        return service.summary(search, itemType, categoryId, stock);
    }

    /** Cuántos productos propuestos por el asistente esperan revisión. */
    @Get("/review-count")
    public ProductReviewDtos.PendingCount reviewCount() {
        return service.pendingCount();
    }

    /**
     * El asistente propone un producto que no está en el catálogo. Queda sin
     * precio y pendiente de revisión; si ya existe uno con ese nombre,
     * devuelve ese.
     */
    @Post("/proposals")
    public ProductResponse propose(@Valid @Body ProductReviewDtos.Proposal request) {
        return service.propose(request);
    }

    /** El asesor aprueba (con precio) o descarta un producto propuesto. */
    @Post("/{id}/review")
    public ProductResponse review(Long id, @Valid @Body ProductReviewDtos.Review request) {
        return service.review(id, request);
    }

    @Get("/{id}")
    public ProductResponse get(Long id) {
        return service.get(id);
    }

    @Post
    @Status(HttpStatus.CREATED)
    public ProductResponse create(@Valid @Body ProductRequest request) {
        return service.create(request);
    }

    @Post("/{id}/suppliers")
    @Status(HttpStatus.CREATED)
    public ProductResponse addSupplier(Long id, @Valid @Body ProductSupplierDtos.Request request) {
        return service.addSupplier(id, request);
    }

    /**
     * La relación se lee también desde el proveedor: qué productos vende.
     *
     * Vive aquí y no en SupplierController porque catalog ya depende de
     * partner; al revés se cerraría el ciclo entre los dos módulos.
     */
    @Get("/by-supplier/{supplierId}")
    public List<ProductResponse> listBySupplier(Long supplierId) {
        return service.listBySupplier(supplierId);
    }

    /** Los proveedores de un producto ordenados por precio, con su variación. */
    @Get("/{id}/supplier-comparison")
    public SupplierPriceDtos.ProductComparison compareSuppliers(Long id) {
        return prices.compareProduct(id);
    }

    @Get("/{id}/supplier-sources")
    public List<SupplierCatalogItemDtos.Response> supplierSources(Long id) {
        return sources.listByProduct(id);
    }

    /**
     * Ranking de proveedores por qué tan buen precio dan en general. Con
     * `productId` se limita a los que surten ese producto.
     *
     * Segmento literal y no colisiona con @Get("/{id}"): "supplier-ranking" no
     * convierte a Long, y Micronaut resuelve los literales antes que las
     * variables.
     */
    @Get("/supplier-ranking")
    public List<SupplierPriceDtos.SupplierRankRow> supplierRanking(@Nullable @QueryValue Integer limit,
                                                                   @Nullable @QueryValue Long productId) {
        return prices.ranking(limit, productId);
    }

    @Put("/{id}/suppliers/{supplierId}")
    public ProductResponse updateSupplier(Long id, Long supplierId,
                                          @Valid @Body ProductSupplierDtos.Update request) {
        return service.updateSupplier(id, supplierId, request);
    }

    @Delete("/{id}/suppliers/{supplierId}")
    public ProductResponse removeSupplier(Long id, Long supplierId) {
        return service.removeSupplier(id, supplierId);
    }

    @Put("/{id}/category")
    public ProductResponse moveToCategory(Long id, @Valid @Body ProductCategoryRequest request) {
        return service.moveToCategory(id, request.categoryId());
    }

    @Put("/{id}")
    public ProductResponse update(Long id, @Valid @Body ProductRequest request) {
        return service.update(id, request);
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void delete(Long id) {
        service.delete(id);
    }
}
