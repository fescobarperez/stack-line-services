package com.erp_maya.export.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.company.service.CompanyNames;
import com.erp_maya.export.dto.ExportDtos;
import com.erp_maya.mail.service.QuotePdfService;
import com.erp_maya.settings.repository.CompanySettingRepository;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.text.Normalizer;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Tablas en PDF para los botones «Exportar». Todos los reportes llevan el mismo
 * encabezado: la empresa y la marca de Stackline, el nombre del reporte, cuándo y
 * quién lo sacó, y los filtros aplicados. Debajo, una tabla por bloque con sus
 * títulos repetidos en cada hoja, fila de totales y número de página. Es texto,
 * no una imagen: se busca, se selecciona y se copia. Mismo motor que la
 * cotización (openhtmltopdf).
 */
@Singleton
public class TablePdfService {

    static final int MAX_FILAS = 5_000;
    /** Hasta estas filas, una tabla no se reparte entre dos hojas. */
    private static final int FILAS_SIN_PARTIR = 12;
    static final int MAX_CELDAS = 50_000;
    static final int MAX_COLUMNAS = 20;
    static final int MAX_BLOQUES = 60;
    static final int MAX_FILTROS = 12;
    /** Una celda más larga se corta: en una tabla ya no se lee, y estira la hoja. */
    static final int MAX_TEXTO = 400;

    private static final String INK = "#25242a";
    private static final String MUTED = "#726a72";
    private static final String BORDER = "#e8dfe3";
    private static final String PRIMARIO = "#8b1e3f";
    private static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /** La marca de Stackline (la «S» de la app), incrustada en el documento. */
    private static final String MARCA = marca();

    /** Las letras que trae la fuente del PDF; lo demás saldría como «#». */
    private static final Charset LETRAS = Charset.forName("windows-1252");

    private final CompanyRepository companies;
    private final CompanySettingRepository settings;
    private final QuotePdfService logos;
    private final TenantContext tenant;
    /** El más grande que se acepta ocupa unos 200 MB mientras se arma: de a uno, para no ahogar un servidor chico. */
    private final Semaphore turnos = new Semaphore(1, true);

    public TablePdfService(CompanyRepository companies, CompanySettingRepository settings, QuotePdfService logos,
                           TenantContext tenant) {
        this.companies = companies;
        this.settings = settings;
        this.logos = logos;
        this.tenant = tenant;
    }

    /** @param quien nombre de quien lo pide; vacío = no se dice */
    public byte[] generar(ExportDtos.PdfRequest pedido, String quien) {
        validar(pedido);
        Empresa empresa = empresa(tenant.getCompanyId());
        String logo = empresa.logoUrl().isBlank() ? null : logos.logoIncrustado(empresa.logoUrl());
        String html = xhtml(pedido, empresa, logo, quien, ZonedDateTime.now(GUATEMALA));
        try {
            if (!turnos.tryAcquire(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Hay otros PDF generándose. Intenta de nuevo en un momento.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Se interrumpió la generación del PDF");
        }
        try {
            return pdf(html);
        } finally {
            turnos.release();
        }
    }

    static byte[] pdf(String html) {
        try (ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = new PdfRendererBuilder();
            b.useFastMode();
            b.withHtmlContent(html, null);
            b.toStream(salida);
            b.run();
            return salida.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo generar el PDF: " + e.getMessage(), e);
        }
    }

    // ── Lo que se acepta ──────────────────────────────────────────────────

    static void validar(@Nullable ExportDtos.PdfRequest pedido) {
        List<ExportDtos.Block> bloques = pedido == null ? List.of() : lista(pedido.blocks());
        int filas = 0;
        int celdas = 0;
        for (ExportDtos.Block b : bloques) {
            int columnas = lista(b.columns()).size();
            if (columnas == 0 || columnas > MAX_COLUMNAS) {
                throw mal("Cada tabla del PDF lleva de 1 a " + MAX_COLUMNAS + " columnas.");
            }
            filas += lista(b.rows()).size();
            celdas += lista(b.rows()).size() * columnas;
        }
        if (filas == 0) throw mal("No hay datos que exportar.");
        if (pedido != null && lista(pedido.filters()).size() > MAX_FILTROS) {
            throw mal("El encabezado admite hasta " + MAX_FILTROS + " filtros.");
        }
        if (bloques.size() > MAX_BLOQUES) throw mal("El PDF admite hasta " + MAX_BLOQUES + " tablas.");
        if (filas > MAX_FILAS || celdas > MAX_CELDAS) {
            throw mal(String.format(Locale.US, "Son %,d filas y es demasiado para un PDF. "
                    + "Aplica un filtro o descárgalo en Excel.", filas));
        }
    }

    /** Sale como 409 con el mensaje, igual que las demás reglas de negocio. */
    private static IllegalStateException mal(String mensaje) {
        return new IllegalStateException(mensaje);
    }

    // ── Datos de la empresa ───────────────────────────────────────────────

    record Empresa(String nombre, String nit, String direccion, String telefono, String logoUrl, String primario) {}

    private Empresa empresa(Long companyId) {
        Company c = companies.findById(companyId).orElse(null);
        String nit = ajuste(companyId, "company.nit");
        return new Empresa(
                CompanyNames.legal(k -> ajuste(companyId, k), c),
                nit.isBlank() && c != null && c.getNit() != null ? c.getNit() : nit,
                ajuste(companyId, "company.address"),
                ajuste(companyId, "company.phone"),
                ajuste(companyId, "company.logo_url"),
                QuotePdfService.color(ajuste(companyId, "brand.primary_color"), PRIMARIO));
    }

    private String ajuste(Long companyId, String clave) {
        return settings.findByCompanyIdAndSettingKey(companyId, clave)
                .map(s -> s.getSettingValue())
                .filter(v -> v != null && !v.isBlank())
                .map(String::trim)
                .orElse("");
    }

    // ── Documento ─────────────────────────────────────────────────────────

    /** Cómo se acomoda la hoja: cuántas letras caben a lo ancho con ese tamaño. */
    enum Hoja {
        VERTICAL(false, 8.5, 112), HORIZONTAL(true, 8.5, 150), HORIZONTAL_CHICA(true, 7.5, 170), HORIZONTAL_MINIMA(true, 6.5, 196);

        final boolean acostada;
        final double puntos;
        final double letras;

        Hoja(boolean acostada, double puntos, double letras) {
            this.acostada = acostada;
            this.puntos = puntos;
            this.letras = letras;
        }

        /** La primera donde cabe la tabla más ancha; todo el documento va en una sola orientación. */
        static Hoja para(double ancho) {
            for (Hoja h : values()) if (ancho <= h.letras) return h;
            return HORIZONTAL_MINIMA;
        }
    }

    static String xhtml(ExportDtos.PdfRequest pedido, Empresa e, @Nullable String logo, String quien, ZonedDateTime ahora) {
        boolean en = "en".equalsIgnoreCase(pedido.lang());
        List<ExportDtos.Block> bloques = lista(pedido.blocks()).stream().filter(b -> !lista(b.rows()).isEmpty()).toList();
        List<double[]> anchos = bloques.stream().map(TablePdfService::anchos).toList();
        Hoja hoja = Hoja.para(anchos.stream().mapToDouble(TablePdfService::suma).max().orElse(0));
        String titulo = texto(pedido.title());
        String contacto = Stream.of(e.nit().isBlank() ? "" : "NIT " + e.nit(), e.direccion(), e.telefono())
                .filter(s -> !s.isBlank()).map(TablePdfService::texto).collect(Collectors.joining(" · "));
        String pie = pie(e.nombre().isBlank() ? pedido.title() : e.nombre() + " · " + nulo(pedido.title()));

        StringBuilder sb = new StringBuilder(4096);
        sb.append("""
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" lang="%s">
            <head><meta http-equiv="Content-Type" content="text/html; charset=UTF-8" /><title>%s</title>
            <style>
              @page { size: %s; margin: 14mm 12mm 16mm 12mm;
                @bottom-left { content: "%s"; font-family: Helvetica, Arial, sans-serif; font-size: 7pt; color: %s; }
                @bottom-right { content: "%s " counter(page) " %s " counter(pages); font-family: Helvetica, Arial, sans-serif; font-size: 7pt; color: %s; } }
              body { margin: 0; font-family: Helvetica, Arial, sans-serif; font-size: %spt; color: %s; }
              table { border-collapse: collapse; }
              .enc { width: 100%%; border-bottom: 2px solid %s; }
              .enc td { vertical-align: middle; padding: 0 0 8px; }
              .enc td.stackline { width: 110px; text-align: right; }
              .stackline table { margin-left: auto; }
              .stackline td { padding: 0; }
              .marca { font-size: 10pt; font-weight: bold; padding-left: 5px !important; }
              .empresa { font-size: 12pt; font-weight: bold; }
              .contacto { font-size: 7.5pt; color: %s; margin-top: 2px; }
              .reporte { width: 100%%; margin-top: 10px; }
              .reporte td { vertical-align: top; padding: 0; }
              .titulo { font-size: 15pt; font-weight: bold; color: %s; }
              .nota { font-size: 8pt; color: %s; margin-top: 2px; }
              .emitido { width: 190px; font-size: 7.5pt; color: %s; text-align: right; }
              .filtros { width: 100%%; margin-top: 8px; table-layout: fixed; background: %s; page-break-inside: avoid; }
              .filtros td { vertical-align: top; padding: 5px 8px; font-size: 8.5pt; word-wrap: break-word; }
              .filtros .de { font-size: 7pt; color: %s; }
              .bloque { margin-top: 14px; }
              .corta { page-break-inside: avoid; }
              .datos { table-layout: fixed; -fs-table-paginate: paginate; }
              .datos tr { page-break-inside: avoid; }
              .datos th, .datos td { padding: 3px 5px; text-align: left; vertical-align: top; word-wrap: break-word; }
              .datos th { font-size: %spt; color: %s; background: %s; vertical-align: bottom; }
              .datos th.nombre { font-size: %spt; color: %s; background: #ffffff; padding: 0 0 5px; }
              .datos td { border-bottom: 1px solid %s; }
              .datos .r { text-align: right; }
              .datos td.r { white-space: nowrap; }
              .datos tr.par td { background: #faf8f9; }
              .datos tr.fuerte td { font-weight: bold; }
              .firma { width: 220px; margin: 60px auto 0; border-top: 1px solid %s; padding-top: 4px; text-align: center; page-break-inside: avoid; }
              .datos tr.total td { font-weight: bold; border-top: 1.5px solid %s; border-bottom: none; background: #ffffff; }
            </style></head>
            <body>
              <table class="enc"><tr>
                %s
                <td><div class="empresa">%s</div><div class="contacto">%s</div></td>
                <td class="stackline"><table><tr><td>%s</td><td class="marca">Stackline</td></tr></table></td>
              </tr></table>
              <table class="reporte"><tr>
                <td><div class="titulo">%s</div>%s</td>
                <td class="emitido">%s %s%s</td>
              </tr></table>
              %s
            """.formatted(
                en ? "en" : "es", titulo,
                hoja.acostada ? "letter landscape" : "letter",
                pie, MUTED,
                en ? "Page" : "Página", en ? "of" : "de", MUTED,
                hoja.puntos, INK,
                e.primario(), MUTED, e.primario(), MUTED, MUTED,
                QuotePdfService.tinte(e.primario(), 0.05), MUTED,
                hoja.puntos - 0.5, e.primario(), QuotePdfService.tinte(e.primario(), 0.08),
                hoja.puntos + 1.5, INK,
                BORDER, INK, e.primario(),
                logo == null ? "" : "<td style=\"width: 56px\">" + logo + "</td>",
                texto(e.nombre()), contacto, MARCA,
                titulo, nulo(pedido.subtitle()).isBlank() ? "" : "<div class=\"nota\">" + texto(pedido.subtitle()) + "</div>",
                en ? "Generated on" : "Generado el", FECHA.format(ahora),
                nulo(quien).isBlank() ? "" : "<br />" + (en ? "by " : "por ") + texto(quien),
                filtros(pedido.filters(), hoja)));

        for (int i = 0; i < bloques.size(); i++) tabla(sb, bloques.get(i), anchos.get(i), hoja, titulo);
        if (!nulo(pedido.signature()).isBlank()) sb.append("<div class=\"firma\">").append(texto(pedido.signature())).append("</div>");
        return sb.append("</body></html>").toString();
    }

    /** Los filtros aplicados, cada uno con su nombre encima; los que vienen vacíos no ocupan lugar. */
    private static String filtros(@Nullable List<ExportDtos.Filter> filtros, Hoja hoja) {
        List<ExportDtos.Filter> utiles = lista(filtros).stream().filter(f -> f != null && !nulo(f.value()).isBlank()).toList();
        if (utiles.isEmpty()) return "";
        int porFila = Math.min(utiles.size(), hoja.acostada ? 4 : 3);
        StringBuilder sb = new StringBuilder("<table class=\"filtros\">");
        for (int i = 0; i < utiles.size(); i += porFila) {
            sb.append("<tr>");
            for (int j = i; j < i + porFila; j++) {
                sb.append("<td>");
                if (j < utiles.size()) {
                    ExportDtos.Filter f = utiles.get(j);
                    sb.append("<div class=\"de\">").append(texto(f.label())).append("</div>").append(texto(f.value()));
                }
                sb.append("</td>");
            }
            sb.append("</tr>");
        }
        return sb.append("</table>").toString();
    }

    private static String marca() {
        try (InputStream in = TablePdfService.class.getResourceAsStream("/reportes/stackline.png")) {
            if (in == null) return "";   // sin el archivo queda el nombre: no por eso se cae el reporte
            return "<img src=\"data:image/png;base64," + Base64.getEncoder().encodeToString(in.readAllBytes())
                    + "\" style=\"width: 22px; height: 22px\" alt=\"Stackline\" />";
        } catch (IOException ex) {
            return "";
        }
    }

    private static void tabla(StringBuilder sb, ExportDtos.Block b, double[] anchos, Hoja hoja, String titulo) {
        List<ExportDtos.Column> columnas = lista(b.columns());
        double suma = suma(anchos);
        // Una tabla angosta (indicador / valor) no se estira a toda la hoja: el dato quedaría lejos de su nombre.
        double ocupa = suma / hoja.letras * 100;
        long ancho = ocupa > 55 ? 100 : Math.round(Math.max(40, ocupa * 1.15));
        // Una tabla corta pasa entera a la hoja siguiente: ni su título ni su total quedan solos. Una larga sí se
        // parte. No usar -fs-page-break-min-height: el motor corta entre el título y la primera fila.
        String clase = b.rows().size() <= FILAS_SIN_PARTIR ? "bloque corta" : "bloque";
        sb.append("<div class=\"").append(clase).append("\"><table class=\"datos\" style=\"width: ").append(ancho).append("%\"><colgroup>");
        for (double a : anchos) {
            sb.append(String.format(Locale.US, "<col style=\"width: %.2f%%\" />", a / suma * 100));
        }
        sb.append("</colgroup><thead>");
        // El nombre va dentro del encabezado: se repite en cada hoja junto con los títulos.
        String nombre = texto(b.title());
        if (!nombre.isBlank() && !nombre.equals(titulo)) {
            sb.append("<tr><th class=\"nombre\" colspan=\"").append(columnas.size()).append("\">").append(nombre).append("</th></tr>");
        }
        sb.append("<tr>");
        for (ExportDtos.Column c : columnas) {
            sb.append(c.right() ? "<th class=\"r\">" : "<th>").append(texto(c.title())).append("</th>");
        }
        sb.append("</tr></thead><tbody>");
        Set<Integer> fuertes = Set.copyOf(lista(b.strong()).stream().filter(Objects::nonNull).toList());
        for (int i = 0; i < b.rows().size(); i++) {
            String clases = (i % 2 == 1 ? "par" : "") + (fuertes.contains(i) ? " fuerte" : "");
            fila(sb, clases.isBlank() ? null : clases.strip(), b.rows().get(i), columnas);
        }
        if (!lista(b.totals()).isEmpty()) fila(sb, "total", b.totals(), columnas);
        sb.append("</tbody></table></div>");
    }

    private static void fila(StringBuilder sb, @Nullable String clase, @Nullable List<String> celdas, List<ExportDtos.Column> columnas) {
        sb.append(clase == null ? "<tr>" : "<tr class=\"" + clase + "\">");
        for (int i = 0; i < columnas.size(); i++) {
            sb.append(columnas.get(i).right() ? "<td class=\"r\">" : "<td>")
              .append(texto(celda(celdas, i))).append("</td>");
        }
        sb.append("</tr>");
    }

    /**
     * Cuántas letras pide cada columna. Un importe pide las suyas completas (no
     * se parte en dos renglones); un texto largo pide hasta 38 y luego baja de línea.
     */
    static double[] anchos(ExportDtos.Block b) {
        List<ExportDtos.Column> columnas = lista(b.columns());
        double[] pide = new double[columnas.size()];
        for (int i = 0; i < pide.length; i++) {
            boolean numero = columnas.get(i).right();
            double largo = palabraMasLarga(columnas.get(i).title());
            for (List<String> fila : lista(b.rows())) largo = Math.max(largo, medida(celda(fila, i)));
            largo = Math.max(largo, medida(celda(b.totals(), i)));
            // Las dos letras de más son el aire entre columnas.
            pide[i] = Math.max(4, numero ? Math.min(largo, 30) : Math.min(largo, 38)) + 2.5;
        }
        return pide;
    }

    private static double palabraMasLarga(@Nullable String s) {
        double max = 0;
        for (String p : nulo(s).split("\\s+")) max = Math.max(max, medida(p));
        return Math.min(max, 18);
    }

    /** Lo que ocupa un texto, en letras: una mayúscula es más ancha que una minúscula o un número. */
    private static double medida(@Nullable String s) {
        String v = nulo(s);
        return v.length() + 0.35 * v.chars().filter(Character::isUpperCase).count();
    }

    private static double suma(double[] v) {
        double s = 0;
        for (double x : v) s += x;
        return s;
    }

    private static @Nullable String celda(@Nullable List<String> fila, int i) {
        return fila == null || i >= fila.size() ? null : fila.get(i);
    }

    // ── Texto ─────────────────────────────────────────────────────────────

    /** Listo para el documento: sin letras que la fuente no tiene, sin pasarse de largo y escapado. */
    static String texto(@Nullable String v) {
        String s = letras(nulo(v)).strip();
        if (s.length() > MAX_TEXTO) s = s.substring(0, MAX_TEXTO - 1) + "…";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** El pie va dentro de una cadena de CSS: ahí una comilla o una barra la cerrarían antes. */
    private static String pie(@Nullable String v) {
        return texto(nulo(v).replace('"', '\'').replace("\\", "/"));
    }

    private static String letras(String s) {
        CharsetEncoder tiene = LETRAS.newEncoder();
        if (tiene.canEncode(s) && s.chars().noneMatch(Character::isISOControl)) return s;
        StringBuilder sb = new StringBuilder(s.length());
        s.codePoints().forEach(c -> {
            if (Character.isISOControl(c)) { sb.append(' '); return; }
            String letra = switch (c) {
                case 0x2212, 0x2010, 0x2011 -> "-";   // signo menos y guiones tipográficos
                case 0x2192 -> "->";
                case 0x2264 -> "<=";
                case 0x2265 -> ">=";
                case 0x202F, 0x2009 -> " ";           // espacios finos de los números
                default -> new String(Character.toChars(c));
            };
            if (!tiene.canEncode(letra)) letra = Normalizer.normalize(letra, Normalizer.Form.NFKC);
            if (tiene.canEncode(letra)) sb.append(letra);
        });
        return sb.toString();
    }

    private static String nulo(@Nullable String v) {
        return v == null ? "" : v;
    }

    private static <T> List<T> lista(@Nullable List<T> v) {
        return v == null ? List.of() : v;
    }
}
