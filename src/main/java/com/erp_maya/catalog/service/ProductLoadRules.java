package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.dto.ProductRequest;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Qué se hace con cada fila de una carga del catálogo. Sin base de datos, para
 * probarlo solo: se le da la fila como venía en el archivo y lo que hay en la empresa.
 *
 * <p>El código decide: si existe se actualiza y si no se crea. Una celda vacía no
 * cambia nada, y los códigos de barras y unidades de venta se agregan a los que ya
 * tiene: una carga no borra. Las reglas de cada dato son las de la ficha.
 */
final class ProductLoadRules {

    static final String CREATE = "create";
    static final String UPDATE = "update";
    static final String SAME = "same";
    static final String ERROR = "error";

    /** Las unidades de venta que caben en una fila, además de la del producto. */
    static final int UNIDADES = 2;

    private static final int MAX_CODIGO = 64;
    private static final int MAX_CODIGOS = 20;
    private static final int MAX_UNIDAD = 20;
    private static final int MAX_UNIDAD_DE_VENTA = 40;
    private static final BigDecimal MAX_NUMERO = new BigDecimal("1000000000");
    private static final String UNIDAD_POR_OMISION = "Unidad";

    /** 1250.5, 1,250.50 o 1.2E3 (así guarda Excel los muy grandes o muy chicos). La coma sola no: «12,5» puede ser cualquiera de los dos. */
    private static final Pattern NUMERO = Pattern.compile("[-+]?(\\d{1,3}(,\\d{3})+|\\d+)?(\\.\\d+)?([eE][-+]?\\d{1,2})?");
    private static final Pattern FRACCION = Pattern.compile("(\\d{1,9})\\s*/\\s*(\\d{1,9})");
    /** Lo que Excel hace con un código largo o con uno como «1-2» si la columna no es de texto. */
    private static final Pattern CIENTIFICA = Pattern.compile("\\d([.,]\\d+)?[eE]\\+\\d+");
    private static final Pattern FECHA = Pattern.compile("\\d{2}/\\d{2}/\\d{4}");
    /** Una fórmula que no encontró lo que buscaba: #N/A, #¡REF!, #¿NOMBRE?… No es el nombre de un producto. */
    private static final Pattern FORMULA_ROTA = Pattern.compile("#[¡¿]?[A-Z0-9/ÁÉÍÓÚ]+[!?]?");

    private ProductLoadRules() {}

    // ── Lo que hay en la empresa ─────────────────────────────────────────

    record UnitNow(Long id, String name, BigDecimal factor, @Nullable BigDecimal price, BigDecimal sellStep) {}

    /**
     * Un producto que ya existe.
     *
     * @param moved ya tuvo movimientos o existencia en la sucursal de la carga
     * @param codes sus códigos de barras en mayúsculas, con la unidad de cada uno (nulo = la del producto)
     */
    record Existing(Long id, String sku, String name, @Nullable String brand, @Nullable Long categoryId, @Nullable String unit,
                    BigDecimal price, BigDecimal cost, @Nullable BigDecimal avgCost, BigDecimal minStock, BigDecimal sellStep,
                    boolean active, boolean tracksStock, boolean usesLots, @Nullable String review, boolean moved,
                    List<UnitNow> units, Map<String, Long> codes) {

        private @Nullable UnitNow unitNamed(String nombre) {
            return units.stream().filter(u -> u.name().equalsIgnoreCase(nombre)).findFirst().orElse(null);
        }
    }

    private record Uom(String code, String name, BigDecimal sellStep) {}

    /** El catálogo de la empresa, ordenado para buscar en él fila por fila. */
    static final class Catalog {
        private final String sucursal;
        private final Map<String, Existing> porSku = new HashMap<>();
        private final Map<String, List<Existing>> porSkuSinMayusculas = new HashMap<>();
        private final Map<String, Existing> porCodigo = new HashMap<>();
        private final Map<String, Long> categorias = new HashMap<>();
        private final Map<String, Uom> unidades = new HashMap<>();
        private final Map<String, String> unidadesUsadas = new HashMap<>();

        Catalog(String sucursal) {
            this.sucursal = sucursal;
        }

        void add(Existing p) {
            porSku.put(p.sku(), p);
            porSkuSinMayusculas.computeIfAbsent(clave(p.sku()), k -> new ArrayList<>()).add(p);
            p.codes().keySet().forEach(c -> porCodigo.put(c, p));
            if (p.unit() != null) unidadesUsadas.putIfAbsent(p.unit().strip().toLowerCase(Locale.ROOT), p.unit().strip());
        }

        void addCategory(Long id, String nombre) {
            categorias.putIfAbsent(ProductService.normalizar(nombre), id);
        }

        /** Se agregan en orden: si dos se escriben igual, gana la primera, como en la ficha. */
        void addUnit(String codigo, String nombre, @Nullable String simbolo, BigDecimal paso) {
            Uom u = new Uom(codigo.strip(), nombre.strip(), paso);
            for (String escrita : Arrays.asList(codigo, nombre, simbolo)) {
                if (escrita != null && !escrita.isBlank()) unidades.putIfAbsent(escrita.strip().toLowerCase(Locale.ROOT), u);
            }
        }

        @Nullable Long categoryId(@Nullable String nombre) {
            return nombre == null ? null : categorias.get(ProductService.normalizar(nombre));
        }

        /** «qq» y «quintal» son el Quintal del catálogo de unidades; si no está ahí, como la escriben los demás productos. */
        private String unidad(String escrita, int largo) {
            String clave = escrita.toLowerCase(Locale.ROOT);
            Uom u = unidades.get(clave);
            if (u != null) return u.name().length() <= largo ? u.name() : u.code();
            return unidadesUsadas.getOrDefault(clave, escrita);
        }

        private BigDecimal paso(String unidad) {
            Uom u = unidades.get(unidad.toLowerCase(Locale.ROOT));
            return u == null ? BigDecimal.ONE : u.sellStep();
        }

        private boolean conoce(String unidad) {
            String clave = unidad.toLowerCase(Locale.ROOT);
            return unidades.containsKey(clave) || unidadesUsadas.containsKey(clave) || clave.equalsIgnoreCase(UNIDAD_POR_OMISION);
        }
    }

    // ── Lo que se decide ─────────────────────────────────────────────────

    record SaveUnit(String name, BigDecimal factor, @Nullable BigDecimal price, BigDecimal sellStep) {}

    /** @param unit la unidad de venta de la que es el código; nulo si es de la del producto */
    record SaveCode(String code, @Nullable String unit) {}

    /** Lo que se escribe. En un producto que ya existe, lo nulo no se toca. */
    record Save(String sku, @Nullable String name, @Nullable String brand, @Nullable String category, @Nullable String unit,
                @Nullable BigDecimal price, @Nullable BigDecimal cost, @Nullable BigDecimal minStock, @Nullable BigDecimal sellStep,
                List<SaveUnit> units, List<SaveCode> codes) {}

    /**
     * @param message      por qué no se puede guardar: todo lo que hay que corregir, no solo lo primero
     * @param note         algo que conviene saber y no impide guardarla
     * @param opening      la existencia inicial que entra
     * @param openingValue lo que suma al inventario
     * @param stockSkipped trae existencia y no entra
     * @param newCategory  la categoría que habrá que crear
     * @param newUnit      una unidad que no está en Unidades de Medida ni la usa otro producto
     */
    record Decision(String action, @Nullable Long productId, @Nullable String message, @Nullable String note,
                    @Nullable BigDecimal opening, BigDecimal openingValue, boolean stockSkipped,
                    @Nullable String newCategory, @Nullable String newUnit, @Nullable Save save) {}

    /**
     * @param archivo en qué fila apareció cada código del archivo; se va llenando. Nulo al
     *                guardar: los repetidos ya quedaron como error al revisar
     */
    static Decision decide(int fila, Map<String, String> celdas, Catalog c, @Nullable Map<String, Integer> archivo) {
        Lector x = new Lector(celdas);
        String sku = x.codigo("sku", "El código");
        Existing p = sku == null ? null : existente(sku, c, x);
        if (sku != null) revisarSku(sku, p, fila, c, archivo, x);
        else if (x.errores.isEmpty()) x.error("Falta el código");
        if (p != null && p.review() != null) {
            x.error(Product.REVIEW_PENDING.equals(p.review())
                    ? "El código es de un producto que está en Inventario → Por revisar: apruébalo primero"
                    : "El código es de un producto descartado en la revisión: usa otro");
        }

        String nombre = x.texto("name", "El nombre", 200);
        String marca = x.texto("brand", "La marca", 80);
        String categoria = x.texto("category", "La categoría", 120);
        String unidad = x.texto("unit", "La unidad", MAX_UNIDAD_DE_VENTA);
        BigDecimal precio = x.numero("price", "El precio", 2);
        BigDecimal costo = x.numero("cost", "El costo", 4);
        BigDecimal minimo = x.numero("minStock", "El mínimo", 3);
        BigDecimal existencia = x.numero("stock", "La existencia inicial", 3);
        BigDecimal paso = x.paso("sellStep");

        if (sku != null && x.celda("name") == null && !c.porSkuSinMayusculas.containsKey(clave(sku))) x.error("Falta el nombre: el código no existe y sería un producto nuevo");
        if (unidad != null) {
            // La que ya tiene, aunque esté escrita distinto en el catálogo de unidades.
            unidad = p != null && p.unit() != null && unidad.equalsIgnoreCase(p.unit().strip()) ? p.unit().strip() : c.unidad(unidad, MAX_UNIDAD);
            if (unidad.length() > MAX_UNIDAD) x.error("La unidad admite hasta " + MAX_UNIDAD + " caracteres");
        }
        String unidadFinal = unidad != null ? unidad : p != null ? p.unit() : UNIDAD_POR_OMISION;

        List<SaveUnit> unidades = new ArrayList<>();
        List<SaveCode> codigos = codigos(x, "barcodes", null);
        leerUnidades(x, p, c, unidadFinal, unidades, codigos);
        List<SaveCode> codigosNuevos = revisarCodigos(codigos, sku, p, fila, c, archivo, x);

        if (!x.errores.isEmpty()) {
            return new Decision(ERROR, p == null ? null : p.id(), String.join(". ", x.errores), null, null, BigDecimal.ZERO, false, null, null, null);
        }

        BigDecimal precioFinal = precio != null ? precio : p != null ? p.price() : BigDecimal.ZERO;
        BigDecimal costoFinal = costo != null ? costo : p != null ? p.cost() : BigDecimal.ZERO;
        List<String> notas = new ArrayList<>();
        if (precioFinal.signum() == 0) notas.add("No tiene precio de venta");
        else if (precioFinal.compareTo(costoFinal) < 0) notas.add("El precio es menor que el costo");
        if (p != null && !p.active()) notas.add("Está desactivado: se actualiza, pero no sale en la caja");

        BigDecimal entra = existencia == null || existencia.signum() == 0 ? null : existencia;
        String noEntra = entra == null || p == null ? null : porQueNoEntra(p, c.sucursal);
        if (noEntra != null) {
            notas.add(noEntra);
            entra = null;
        }
        BigDecimal valorUnitario = p != null && p.avgCost() != null && p.avgCost().signum() > 0 ? p.avgCost() : costoFinal;
        if (entra != null && valorUnitario.signum() == 0) notas.add("No tiene costo: su existencia entra sin valor");

        Save save = p == null
                ? new Save(sku, nombre, marca, categoria, unidadFinal, precioFinal, costoFinal, minimo == null ? BigDecimal.ZERO : minimo,
                        paso == null ? c.paso(unidadFinal) : paso, unidades, codigosNuevos)
                : new Save(p.sku(), distinto(nombre, p.name()), distinto(marca, p.brand()),
                        categoria != null && Objects.equals(c.categoryId(categoria), p.categoryId()) && p.categoryId() != null ? null : categoria,
                        unidad != null && p.unit() != null && unidad.equalsIgnoreCase(p.unit().strip()) ? null : unidad,
                        distinto(precio, p.price()), distinto(costo, p.cost()), distinto(minimo, p.minStock()), distinto(paso, p.sellStep()),
                        unidades, codigosNuevos);
        String accion = p == null ? CREATE : cambia(save) || entra != null ? UPDATE : SAME;
        return new Decision(accion, p == null ? null : p.id(), null, notas.isEmpty() ? null : String.join(". ", notas), entra,
                entra == null ? BigDecimal.ZERO : entra.multiply(valorUnitario), noEntra != null,
                save.category() != null && c.categoryId(categoria) == null ? categoria : null,
                save.unit() != null && !c.conoce(save.unit()) ? save.unit() : null, SAME.equals(accion) ? null : save);
    }

    // ── El código ────────────────────────────────────────────────────────

    /** El de ese código. Si nadie lo tiene igual, el que solo cambia en mayúsculas: «ab-1» no es otro producto que «AB-1». */
    private static @Nullable Existing existente(String sku, Catalog c, Lector x) {
        Existing igual = c.porSku.get(sku);
        if (igual != null) return igual;
        List<Existing> parecidos = c.porSkuSinMayusculas.getOrDefault(clave(sku), List.of());
        if (parecidos.size() > 1) x.error("Hay " + parecidos.size() + " productos con el código " + sku + " que solo cambian en mayúsculas: escríbelo igual que el que quieres");
        return parecidos.size() == 1 ? parecidos.get(0) : null;
    }

    private static void revisarSku(String sku, @Nullable Existing p, int fila, Catalog c, @Nullable Map<String, Integer> archivo, Lector x) {
        Integer antes = archivo == null ? null : archivo.putIfAbsent(clave(sku), fila);
        if (antes != null) x.error("El código " + sku + " ya está en la fila " + antes);
        Existing dueno = c.porCodigo.get(clave(sku));
        if (dueno == null) return;
        if (p == null || !dueno.id().equals(p.id())) x.error("El código " + sku + " es el código de barras de " + dueno.name());
        else if (dueno.codes().get(clave(sku)) != null) x.error("El código " + sku + " es el código de barras de una de sus unidades de venta");
    }

    private static List<SaveCode> codigos(Lector x, String campo, @Nullable String unidad) {
        String escritos = x.celda(campo);
        if (escritos == null) return new ArrayList<>();
        if (FORMULA_ROTA.matcher(escritos).matches()) {
            x.error("El código de barras es una fórmula con error: " + escritos);
            return new ArrayList<>();
        }
        List<String> partes = List.of(escritos.split("[,;|]"));
        if (partes.stream().anyMatch(s -> estropeado(s.strip()))) {
            x.error("Excel cambió el código de barras a " + escritos + ": pon la columna como Texto y vuelve a escribirlo");
            return new ArrayList<>();
        }
        try {
            return new ArrayList<>(ProductSaleUnits.codigos(partes).stream().map(s -> new SaveCode(s, unidad)).toList());
        } catch (IllegalStateException e) {
            x.error(e.getMessage());
            return new ArrayList<>();
        }
    }

    /** Un código dice un solo producto y una sola unidad. Devuelve los que hay que agregar o cambiar de unidad. */
    private static List<SaveCode> revisarCodigos(List<SaveCode> codigos, @Nullable String sku, @Nullable Existing p, int fila, Catalog c,
                                                 @Nullable Map<String, Integer> archivo, Lector x) {
        List<SaveCode> nuevos = new ArrayList<>();
        Map<String, String> vistos = new HashMap<>();
        int suyos = p == null ? 0 : p.codes().size();
        for (SaveCode codigo : codigos) {
            String clave = clave(codigo.code());
            if (vistos.put(clave, codigo.code()) != null) {
                x.error("El código de barras " + codigo.code() + " está en dos unidades del producto; déjalo en una");
                continue;
            }
            boolean esSuSku = sku != null && clave.equals(clave(sku));
            if (esSuSku && codigo.unit() != null) {
                x.error("El código " + codigo.code() + " es el del producto; " + codigo.unit() + " necesita otro");
                continue;
            }
            Integer antes = archivo == null || esSuSku ? null : archivo.putIfAbsent(clave, fila);
            if (antes != null) x.error("El código de barras " + codigo.code() + " ya está en la fila " + antes);
            Existing dueno = c.porCodigo.get(clave);
            if (dueno != null && (p == null || !dueno.id().equals(p.id()))) {
                x.error("El código de barras " + codigo.code() + " ya es de " + dueno.name());
                continue;
            }
            List<Existing> conEseSku = c.porSkuSinMayusculas.getOrDefault(clave, List.of());
            conEseSku.stream().filter(o -> p == null || !o.id().equals(p.id())).findFirst()
                    .ifPresent(o -> x.error("El código de barras " + codigo.code() + " es el código de " + o.name()));
            if (dueno == null) {
                suyos++;
                nuevos.add(codigo);
            } else {
                Long unidad = codigo.unit() == null || p.unitNamed(codigo.unit()) == null ? null : p.unitNamed(codigo.unit()).id();
                if (!Objects.equals(unidad, p.codes().get(clave)) || (codigo.unit() != null && unidad == null)) nuevos.add(codigo);
            }
        }
        if (suyos > MAX_CODIGOS) x.error("Un producto admite hasta " + MAX_CODIGOS + " códigos de barras");
        return nuevos;
    }

    // ── Las unidades de venta ────────────────────────────────────────────

    /** Las que nacen o cambian, en `unidades`; sus códigos se suman a `codigos`. Lo que la fila no dice queda como estaba. */
    private static void leerUnidades(Lector x, @Nullable Existing p, Catalog c, @Nullable String unidadDelProducto,
                                     List<SaveUnit> unidades, List<SaveCode> codigos) {
        int errores = x.errores.size();
        Map<String, ProductRequest.SaleUnit> quedan = new LinkedHashMap<>();
        if (p != null) p.units().forEach(u -> quedan.put(clave(u.name()), pedida(u.name(), u.factor(), u.price(), u.sellStep())));
        List<ProductRequest.SaleUnit> deLaFila = new ArrayList<>();
        for (int i = 1; i <= UNIDADES; i++) {
            String campo = "unit" + i;
            String escrita = x.texto(campo, "La unidad de venta " + i, MAX_UNIDAD_DE_VENTA);
            BigDecimal trae = x.trae(campo + "Factor", escrita == null ? "la unidad de venta " + i : escrita);
            BigDecimal precio = x.numero(campo + "Price", "El precio de " + (escrita == null ? "la unidad de venta " + i : escrita), 2);
            if (escrita == null) {
                if (trae != null || precio != null || x.celda(campo + "Barcodes") != null) x.error("Falta el nombre de la unidad de venta " + i);
                continue;
            }
            UnitNow actual = p == null ? null : p.unitNamed(escrita);
            String nombre = actual != null ? actual.name() : c.unidad(escrita, MAX_UNIDAD_DE_VENTA);
            if (actual == null && p != null) actual = p.unitNamed(nombre);
            codigos.addAll(codigos(x, campo + "Barcodes", nombre));
            SaveUnit queda = actual == null
                    ? new SaveUnit(nombre, trae, precio, c.paso(nombre))
                    : new SaveUnit(actual.name(), trae == null ? actual.factor() : trae, precio == null ? actual.price() : precio, actual.sellStep());
            quedan.remove(clave(nombre));
            deLaFila.add(pedida(queda.name(), queda.factor(), queda.price(), queda.sellStep()));
            if (actual == null || distinto(trae, actual.factor()) != null || distinto(precio, actual.price()) != null) unidades.add(queda);
        }
        // Sin tocar las unidades ni la del producto no hay nada nuevo que revisar.
        boolean cambiaLaSuya = p != null && !Objects.equals(unidadDelProducto, p.unit());
        if ((deLaFila.isEmpty() && !cambiaLaSuya) || x.errores.size() > errores) return;
        deLaFila.addAll(quedan.values());
        Product ficha = new Product();
        ficha.setUnit(unidadDelProducto);
        try {
            ProductSaleUnits.revisar(ficha, deLaFila);
        } catch (IllegalStateException e) {
            x.error(e.getMessage());
        }
    }

    private static ProductRequest.SaleUnit pedida(String nombre, @Nullable BigDecimal trae, @Nullable BigDecimal precio, BigDecimal paso) {
        return new ProductRequest.SaleUnit(null, nombre, trae, precio, paso, null, null);
    }

    // ── La existencia inicial ────────────────────────────────────────────

    /** La existencia inicial es con la que arranca un producto. Después se corrige contando, no cargando. */
    private static @Nullable String porQueNoEntra(Existing p, String sucursal) {
        if (!p.tracksStock()) return "No lleva existencias: la del archivo no entra";
        if (p.usesLots()) return "Maneja lotes: su existencia no entra aquí, agrégala en Inventario → Ajustes con su lote";
        return p.moved() ? "Ya tiene movimientos en " + sucursal + ": su existencia no cambia" : null;
    }

    // ── Comparar ─────────────────────────────────────────────────────────

    private static boolean cambia(Save s) {
        return s.name() != null || s.brand() != null || s.category() != null || s.unit() != null || s.price() != null || s.cost() != null
                || s.minStock() != null || s.sellStep() != null || !s.units().isEmpty() || !s.codes().isEmpty();
    }

    private static @Nullable String distinto(@Nullable String nuevo, @Nullable String actual) {
        return nuevo == null || nuevo.equals(actual) ? null : nuevo;
    }

    private static @Nullable BigDecimal distinto(@Nullable BigDecimal nuevo, @Nullable BigDecimal actual) {
        return nuevo == null || (actual != null && nuevo.compareTo(actual) == 0) ? null : nuevo;
    }

    private static String clave(String codigo) {
        return codigo.toUpperCase(Locale.ROOT);
    }

    private static boolean estropeado(String codigo) {
        return CIENTIFICA.matcher(codigo).matches() || FECHA.matcher(codigo).matches();
    }

    // ── Leer las celdas ──────────────────────────────────────────────────

    /** Lee las celdas de una fila y va juntando todo lo que está mal. Nulo = vacía. */
    private static final class Lector {
        private final Map<String, String> celdas;
        private final List<String> errores = new ArrayList<>();

        Lector(Map<String, String> celdas) {
            this.celdas = celdas;
        }

        void error(String que) {
            errores.add(que);
        }

        /** Sin saltos de línea ni espacios de más, que en un nombre pegado de otro lado no se ven. */
        @Nullable String celda(String campo) {
            String v = celdas.get(campo);
            if (v == null) return null;
            String limpia = v.replaceAll("[\\p{Cntrl}\\s\\u00A0\\uFEFF]+", " ").strip();
            return limpia.isEmpty() ? null : limpia;
        }

        @Nullable String texto(String campo, String nombre, int largo) {
            String v = celda(campo);
            if (v != null && FORMULA_ROTA.matcher(v).matches()) {
                error(nombre + " es una fórmula con error: " + v);
                return null;
            }
            if (v == null || v.length() <= largo) return v;
            error(nombre + " admite hasta " + largo + " caracteres y tiene " + v.length());
            return null;
        }

        @Nullable String codigo(String campo, String nombre) {
            String v = texto(campo, nombre, MAX_CODIGO);
            if (v == null || !estropeado(v)) return v;
            error("Excel cambió el código a " + v + ": pon la columna como Texto y vuelve a escribirlo");
            return null;
        }

        /** Mayor o igual que cero, redondeado a lo que guarda la ficha: una hoja con fórmulas trae 47.250000001. */
        @Nullable BigDecimal numero(String campo, String nombre, int decimales) {
            BigDecimal n = leer(campo, nombre, false);
            if (n == null) return null;
            if (n.signum() < 0) {
                error(nombre + " no puede ser negativo: " + celda(campo));
                return null;
            }
            if (n.compareTo(MAX_NUMERO) > 0) {
                error(nombre + " es demasiado grande: " + celda(campo));
                return null;
            }
            return n.setScale(decimales, RoundingMode.HALF_UP);
        }

        @Nullable BigDecimal paso(String campo) {
            BigDecimal n = leer(campo, "«Se vende de a»", true);
            try {
                return n == null ? null : SellStep.valido(n);
            } catch (IllegalStateException e) {
                error(e.getMessage());
                return null;
            }
        }

        /** Lo que trae una unidad de venta; si es mayor que cero y cabe, lo revisa la regla de la ficha. */
        @Nullable BigDecimal trae(String campo, String unidad) {
            BigDecimal n = leer(campo, "Lo que trae " + unidad, true);
            return n == null || n.compareTo(MAX_NUMERO) > 0 ? n : n.setScale(6, RoundingMode.HALF_UP);
        }

        private @Nullable BigDecimal leer(String campo, String nombre, boolean fraccion) {
            String v = celda(campo);
            if (v == null) return null;
            if (FECHA.matcher(v).matches()) {
                error("Excel cambió a fecha «" + nombre.replace("«", "").replace("»", "") + "»: escríbelo con decimales, como 0.5");
                return null;
            }
            // «Q 1,250.00» copiado de otra hoja es 1250.
            String n = v.replaceFirst("^(?i)(GTQ|Q)\\.?\\s*", "").replace(" ", "");
            Matcher f = FRACCION.matcher(n);
            if (fraccion && f.matches() && Long.parseLong(f.group(2)) > 0) {
                return new BigDecimal(f.group(1)).divide(new BigDecimal(f.group(2)), 6, RoundingMode.HALF_UP);
            }
            if (!n.isEmpty() && NUMERO.matcher(n).matches()) {
                try {
                    return new BigDecimal(n.replace(",", ""));
                } catch (NumberFormatException e) {
                    // Un punto o una «E» sueltos: cae en el mismo aviso.
                }
            }
            error(nombre + " no es un número: " + v + ". Escríbelo como 1250.50");
            return null;
        }
    }
}
