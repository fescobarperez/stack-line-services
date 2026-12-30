# Stackline · Servicios

Backend del ERP **Stackline**, para comercio y servicios en Guatemala.
Micronaut sobre PostgreSQL, multiempresa.

El front vive en un repositorio aparte: `stack-line-ui`. Los dos se clonan
como hermanos; el despliegue lo orquesta `deploy/` de este repositorio.

## Lo que hay que saber antes de tocar nada

**Todo el código, los comentarios y los mensajes de commit van en español.**
Los identificadores en inglés, como ya está.

**Es un ERP contable en producción incipiente.** Un error aquí no rompe una
pantalla: descuadra un libro mayor, duplica un ingreso o le cobra de más a
un cliente. Ante la duda, fallar ruidosamente es mejor que continuar con un
dato dudoso.

## Arranque

```bash
cp .env.example .env      # y poner DB_PASSWORD
./gradlew run             # o el botón de IntelliJ, da igual
```

`Application.main` carga el `.env` del directorio de trabajo y activa el
ambiente `dev`, así que no hay variables que exportar. Lo que ya venga del
entorno gana sobre el archivo.

Hay **un solo ambiente: `dev`**, contra una base PostgreSQL en RDS que
comparten tu máquina y el servidor desplegado. No existe base local. Lo que
borres probando se ve en el servidor.

## Arquitectura

- **Micronaut 5**, Java 25, Gradle con Kotlin DSL
- **PostgreSQL** con **Liquibase**; Hibernate no genera esquema (`hbm2ddl=none`)
- **Multiempresa** por `company_id` en cada tabla, resuelto por `TenantContext`
  desde el JWT. Toda consulta filtra por empresa — omitirlo filtra datos entre
  clientes.
- **JWT bearer**. `/api/auth/login` es anónimo; el resto exige token.

Un paquete por dominio bajo `com.erp_maya`: `pos`, `catalog`, `inventory`,
`project`, `receivable`, `payable`, `purchasing`, `accounting`,
`authorization`, `fel`, `bank`, `payroll`, `quote`, `sequence`, `settings`…
Cada uno con `domain` / `repository` / `dto` / `service` / `controller`.

## Reglas que cuestan caro romper

**Una migración aplicada no se edita.** Liquibase guarda su checksum; cambiarla
rompe el arranque en toda base que ya la tenga. Se corrige con una migración
nueva. Van en `src/main/resources/db/changelog/changes/NNN_nombre.sql`, en
formato SQL de Liquibase, con `--rollback` y declaradas en el master.

**Las partidas contables nacen solo en `PostingService`.** Resuelve las cuentas
del mapeo de `company_settings`, valida que débitos y créditos cuadren —si no,
lanza excepción en vez de guardar—, resuelve el período y sabe reversar. Nadie
más arma una partida a mano.

**El IVA va incluido en el precio** (Guatemala, 12% configurable). El ingreso es
el total *menos* el impuesto. Registrar el total como ingreso infla las ventas
y paga ISR de más.

**Los importes con signo se suman por `signed_total`**, no por `total`. Una nota
de crédito resta sola; sumar `total` la contaría como venta.

**Un producto se busca por `products.search_text`**, no por sus columnas: ahí van
juntos nombre, SKU, marca, categoría, códigos de barras, código del proveedor y
descripción. Lo consulta `ProductSearch`; quien cambie uno de esos datos fuera de
`ProductService` tiene que refrescarlo.

**La existencia se bloquea antes de leerla**: `StockService.lock(ids)`, siempre con
todos los productos del documento de una vez. Va ordenado por id para que dos
documentos con los mismos productos no se esperen uno al otro. Toda existencia se
mueve en `StockService.move`; la única excepción es `OpeningStock`, la existencia
inicial de una carga del catálogo.

**La carga del catálogo (`ProductLoadService`) no pasa por `ProductService`**: escribe
miles de productos por consulta, en bloques. Una regla nueva de la ficha (un dato
obligatorio, un tope) va también en `ProductLoadRules`, o por ahí se podrá saltar.

**Un renglón de venta tiene dos cantidades**: `quantity`, en la unidad en que se
vendió («1 Quintal»), y `stock_quantity`, lo que salió de la existencia («100
libras»). Para mover o sumar existencia se usa `getStockQuantity()`; para cobrar,
imprimir o devolver, `quantity`. El factor queda copiado en el renglón: cambiar la
ficha no cambia lo ya vendido.

**El precio de un producto lo calcula solo `PriceService`** (paquete `pricing`), y lo
usan la caja, las cotizaciones y TINO: de los que le tocan al cliente —el de su
lista y el de volumen— el más bajo. `products.price` es el precio público, no lo que
se cobra. Una venta con un precio más alto se rechaza; con uno más bajo, la
diferencia cuenta como descuento y pasa por su autorización (`SaleDiscountPolicy`).

**Cómo vende la caja lo dice `PosOptions`** (Configuración → Punto de venta): si vende al
crédito, si exige límite y qué hace sin existencia (`avisar`, `autorizar`, `bloquear`). Lo
revisan `PosCreditService` y `SaleStockPolicy` al registrar la venta, solo en las del
mostrador: la factura de un proyecto y Caja clínica no dependen de eso. Una venta al
crédito siempre lleva cliente, y en el turno va a `sales_credit`, nunca a `sales_total`
ni al efectivo esperado. `/api/pos/options` y `/api/pos/credit` se lo dicen a la caja sin
pedirle al cajero permiso de Configuración ni de Clientes.
Quien cobra es quien tiene la sesión abierta: lo pasa `SaleController`, no la petición.

**La venta se guarda primero y su factura sale después.** Cómo salen lo decide la consola
por empresa (`FelSettingsService.modo`: `simulado`, `pruebas` o `produccion`), y cada DTE
se queda para siempre con el modo en que nació: uno simulado nunca se envía. Con la
certificación activa, `FelService.certify` solo deja el DTE `pendiente` dentro de la
transacción de la venta; lo envía `FelJobs` cuando esa transacción termina, y si falla lo
reintenta cada 15 segundos según `next_attempt_at`. Tres reglas:
- **Nunca se llama al certificador dentro de la transacción de una venta.** Todo lo que
  cambia el DTE va por `FelOutbox`, cada paso en su propia transacción.
- **`reference` no cambia en un reintento**: con ella el certificador reconoce la repetida
  (`BUS-003`) y devuelve la que ya emitió. Cambia solo al corregir una rechazada.
- **Anular va primero en la SAT y después aquí**: `SaleVoidService` lo hace al final, con todo
  lo demás ya escrito pero sin confirmar. Si la SAT no anula, se deshace y la venta sigue vigente.
  La anulación es otro documento firmado (`annulment_xml`); si no llega, la anulación igual vale.

`rechazado` es que el dato está mal (se corrige en Facturación, no se reintenta solo);
`unanswered` es que no se sabe si salió: ahí no se descarta ni se anula sin averiguarlo.
Para pruebas está `DigifactDePrueba`, un certificador falso que se cae a la mitad.

**Una cotización puede llevar el IVA dentro o sumarlo** (`quotes.prices_include_tax`, fijo
desde que se crea; lo decide la empresa con el ajuste del mismo nombre). Los totales salen
solo de `QuoteChargeService.totales`. Con el IVA dentro, las líneas suman el total y no el
subtotal: un costo entra con `costoComoPrecio` y un cargo que cuenta como gasto sale con
`sinIva`.

**`IllegalStateException` se traduce a HTTP 409** (ver `IllegalStateHandler`).
Es la vía para reglas de negocio violadas, con un mensaje que diga qué hacer.

**Cuidado con `@Transactional` y las llamadas internas.** Una llamada de un
método a otro de la misma clase no pasa por el proxy de Micronaut y pierde la
transacción — de ahí salen los `LazyInitializationException`.

**Nunca un secreto en el repositorio.** Es público. La contraseña de la base y
el secreto JWT llegan por variable de entorno: del `.env` local o del `.env`
del servidor. Revisar el diff antes de commitear; el IDE agrega archivos solos.

## Dominio

Guatemala: facturación electrónica **FEL/SAT** con tipos de DTE (`FACT`, `NCRE`,
`NDEB`…), IVA incluido, Régimen General por lo devengado.

Piezas propias del negocio, por si no son obvias:

- **La factura se dibuja una sola vez**, en `invoice/InvoiceDocument`: la misma página se ve en
  la pantalla (`GET /api/sales/{id}/document`), se imprime, sale en PDF y va por correo. Se arma
  con tablas porque openhtmltopdf no entiende flexbox, y el alto del rollo se mide, no se estima.
- **El número de una factura es el de la SAT**: «serie-número» del DTE, en `sales.fiscal_number`, que
  escribe `FelOutbox` al certificar. Para mostrarlo, `Sale.visibleNumber()` (o `InvoiceText.numero` en
  el papel): si todavía no la certifican o es simulada, da el correlativo (`doc_number`). Este queda
  para lo que la nombra antes de certificarse: inventario, partidas, bancos. Las búsquedas, por los dos.
- **Diseños de factura**: papel + base + opciones (`InvoiceStyle`); `InvoiceRoll` dibuja el rollo,
  `InvoiceSheet` las hojas, `InvoiceStamp` la «ANULADA» que el diseño movió de su lugar, e
  `InvoiceText` lo que dicen todos. Lo fiscal no es una opción. Se
  administran en la consola: guardar deja un borrador y publicar inserta una fila en
  `invoice_design_versions`, que no se modifica porque hay facturas emitidas con ella. Por lo
  mismo, un cambio que se note en el papel es una **base nueva** en `InvoiceStyle.BASES`, no un
  retoque a la que ya se publicó; «Rollo estándar» tiene que salir siempre igual. La migración 155
  dejó uno publicado por cada papel y base; una base nueva agrega el suyo en otra migración.
- **Una factura emitida no cambia de aspecto ni de datos.** Quien guarda un documento le pide antes
  su `look` a `InvoiceLooks.paraEmitir`: versión del diseño que la empresa eligió para esa área, pie,
  logo, color, y nombre, NIT, dirección y teléfono de ese día. Queda en `sales.invoice_look_id` y no se
  modifica; igual el nombre y el código del producto en `sale_items` (`SaleItem.description()`, no
  `getProduct().getName()`). Un dato nuevo que salga impreso se congela en los mismos lugares.
  El logo se baja al guardarlo en Configuración (`InvoiceLogos`): vender no sale a internet.
  `sales.origin` dice de dónde salió la venta (`pos`, `salud`, `proyectos`); quien facture desde
  otro módulo lo pasa a `SaleService.createInterna`.
- **Turnos de caja**: una caja abierta se asocia a un usuario y hay que cerrarla
  con su arqueo antes de operar al día siguiente.
  Si se contó por billete y moneda, `cash_registers.cash_count` guarda el conteo y tiene
  que sumar `closing_amount` (`CashCount.para`). Qué valores se cuentan lo dice la empresa
  (`pos.cash_bills`, `pos.cash_coins`); cambiarlos no altera los cortes ya hechos.
- **Autorizaciones**: motor genérico y reutilizable con niveles jerárquicos, por
  PIN o por bandeja. Se usa en descuentos libres del POS, ventas sobre el límite de
  crédito o sin existencia, y en sobrecosto y sobrefacturación de proyectos. Un tipo nuevo
  va en `AuthorizationDefaults` y en una migración para las empresas que ya existen.
- **Proyectos**: siguen la rentabilidad de un trabajo. Contratado congelado al
  convertir la cotización, ejecutado, comprometido, facturado y cobrado.
- **Materia prima**: `products.item_type` decide si algo se vende en POS, se
  consume en un proyecto o es un servicio. La categoría es solo agrupación.
- **Unidad de compra**: `purchase_factor` traduce «un paquete de 100 tornillos»
  a 100 unidades en bodega, dividiendo el costo.

## Verificar antes de dar algo por hecho

`./gradlew compileJava` **no** basta. Muchos errores de esta base solo aparecen
al ejecutar: proxies de transacción, columnas generadas, consultas nativas que
devuelven una forma distinta a la esperada. Levantar el servicio y pegarle con
`curl` es la única prueba que cuenta.

Al probar contra la base compartida, **limpiar lo que se creó** — y filtrar por
una marca propia, no por nombre de producto o patrones amplios.

## Despliegue

En `deploy/README.md`. Resumen: Docker Compose con el backend y Caddy en una
EC2, RDS aparte, publicación **manual** desde Actions.
