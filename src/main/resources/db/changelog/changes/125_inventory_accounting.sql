--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Compras, costo de ventas y mermas llegan a contabilidad.
--
-- Hasta ahora la venta registraba el ingreso pero no lo que costó, y ni la
-- entrada de mercadería, ni la factura y el pago del proveedor, ni los ajustes
-- de inventario dejaban partida. Cada una pasa a tener su caso en Contabilidad →
-- Partidas automáticas (PostingCase, Java), con la plantilla por defecto que se
-- siembra aquí. Diseño: docs/partidas-automaticas/SPEC.md.
--
-- Lo anterior a esta migración queda como está, sin partida: contabilizarlo
-- ahora cambiaría meses cerrados y duplicaría lo que se haya anotado a mano.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:125-movement-unit-cost
--comment: El costo con que se movió cada unidad. Sirve para devolverla al mismo costo con que salió.
ALTER TABLE stock_movements ADD COLUMN unit_cost NUMERIC(18,6);
COMMENT ON COLUMN stock_movements.unit_cost IS
    'Costo por unidad de existencia al momento del movimiento. Nulo: anterior a la 125 o producto sin costo.';
--rollback ALTER TABLE stock_movements DROP COLUMN unit_cost;

--changeset erp_maya:125-invoice-merchandise
--comment: Qué parte de la factura del proveedor saldó mercadería de su orden de compra.
ALTER TABLE purchase_invoices ADD COLUMN merchandise_amount NUMERIC(14,2);
COMMENT ON COLUMN purchase_invoices.merchandise_amount IS
    'Parte sin IVA recuperable que corresponde a mercadería de la orden de compra. Nulo: anterior a la 125, sin partida.';
--rollback ALTER TABLE purchase_invoices DROP COLUMN merchandise_amount;

--changeset erp_maya:125-supplier-payment-bank
--comment: De qué cuenta bancaria salió el pago al proveedor y el movimiento que dejó ahí.
ALTER TABLE supplier_payments ADD COLUMN bank_account_id BIGINT REFERENCES bank_accounts (id);
ALTER TABLE supplier_payments ADD COLUMN bank_movement_id BIGINT REFERENCES bank_movements (id);
--rollback ALTER TABLE supplier_payments DROP COLUMN bank_movement_id, DROP COLUMN bank_account_id;

--changeset erp_maya:125-new-accounts
--comment: Las dos cuentas nuevas, junto a Proveedores y a Costo de ventas de cada empresa, con el primer código libre. Idempotente.
-- En una empresa nueva son 210102 y 510102 (DefaultPostingTemplates.ACCOUNTS). Una
-- que ya existía pudo usar esos códigos para otra cosa: por eso se busca el libre.
INSERT INTO accounts (company_id, parent_id, level, normal_balance, allows_entries, code, name)
SELECT v.company_id, v.parent_id, v.level, v.saldo, TRUE,
       (SELECT v.prefijo || lpad(n::text, 2, '0')
        FROM generate_series(1, 99) AS n
        WHERE NOT EXISTS (SELECT 1 FROM accounts x
                          WHERE x.company_id = v.company_id AND x.code = v.prefijo || lpad(n::text, 2, '0'))
        ORDER BY n LIMIT 1),
       v.nombre
FROM (
    SELECT a.company_id, a.parent_id, a.level, d.saldo, d.nombre,
           COALESCE(p.code, left(a.code, greatest(length(a.code) - 2, 1))) AS prefijo
    FROM (VALUES
        ('posting.payable',       'posting.goods_received', 'credit', 'Mercadería recibida por facturar'),
        ('posting.cost_of_sales', 'posting.shrinkage',      'debit',  'Mermas y faltantes de inventario')
    ) AS d(vecina, clave, saldo, nombre)
    JOIN company_settings s ON s.setting_key = d.vecina AND s.setting_value ~ '^[0-9]+$'
    JOIN accounts a ON a.id = s.setting_value::bigint AND a.company_id = s.company_id
    LEFT JOIN accounts p ON p.id = a.parent_id
    WHERE NOT EXISTS (SELECT 1 FROM company_settings y
                      WHERE y.company_id = s.company_id AND y.setting_key = d.clave)
      AND NOT EXISTS (SELECT 1 FROM accounts x
                      WHERE x.company_id = a.company_id AND x.name = d.nombre)
) AS v;

INSERT INTO company_settings (company_id, setting_key, setting_value, category)
SELECT a.company_id, d.clave, CAST(min(a.id) AS VARCHAR), 'accounting'
FROM (VALUES
    ('posting.goods_received', 'Mercadería recibida por facturar'),
    ('posting.shrinkage',      'Mermas y faltantes de inventario')
) AS d(clave, nombre)
JOIN accounts a ON a.name = d.nombre AND a.allows_entries
WHERE NOT EXISTS (SELECT 1 FROM company_settings y
                  WHERE y.company_id = a.company_id AND y.setting_key = d.clave)
GROUP BY a.company_id, d.clave;
--rollback DELETE FROM company_settings WHERE setting_key IN ('posting.goods_received', 'posting.shrinkage');

--changeset erp_maya:125-posting-templates
--comment: Plantillas y asociaciones por defecto de los casos nuevos, para las empresas que ya existen. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates (Java).
CREATE TEMPORARY TABLE tmp_125_lineas (
    use_case VARCHAR(60), pos INTEGER, side VARCHAR(6), clave VARCHAR(80), doc BOOLEAN,
    amounts VARCHAR(200), descr VARCHAR(200), cc BOOLEAN);
INSERT INTO tmp_125_lineas VALUES
    ('pos.costo_venta',    1, 'debit',  'posting.cost_of_sales',     FALSE, 'costo',      'Costo {ref}',                TRUE),
    ('pos.costo_venta',    2, 'credit', 'posting.inventory',         FALSE, 'costo',      'Salida de inventario {ref}', TRUE),
    ('compra.recepcion',   1, 'debit',  'posting.inventory',         FALSE, 'costo',      '{descripcion}',              FALSE),
    ('compra.recepcion',   2, 'credit', 'posting.goods_received',    FALSE, 'costo',      '{descripcion}',              FALSE),
    ('cxp.factura',        1, 'debit',  'posting.goods_received',    FALSE, 'mercaderia', '{descripcion}',              FALSE),
    ('cxp.factura',        2, 'debit',  'posting.cost_of_sales',     TRUE,  'gasto',      '{descripcion}',              TRUE),
    ('cxp.factura',        3, 'debit',  'posting.tax_credit',        FALSE, 'iva',        'IVA {ref}',                  FALSE),
    ('cxp.factura',        4, 'credit', 'posting.payable',           FALSE, 'total',      '{descripcion}',              FALSE),
    ('cxp.pago',           1, 'debit',  'posting.payable',           FALSE, 'monto',      '{descripcion}',              FALSE),
    ('cxp.pago',           2, 'credit', 'posting.cash',              TRUE,  'monto',      '{descripcion}',              FALSE),
    ('inventario.ajuste',  1, 'debit',  'posting.shrinkage',         FALSE, 'faltante',   '{descripcion}',              FALSE),
    ('inventario.ajuste',  2, 'credit', 'posting.inventory',         FALSE, 'faltante',   '{descripcion}',              FALSE),
    ('inventario.ajuste',  3, 'debit',  'posting.inventory',         FALSE, 'sobrante',   '{descripcion}',              FALSE),
    ('inventario.ajuste',  4, 'credit', 'posting.shrinkage',         FALSE, 'sobrante',   '{descripcion}',              FALSE),
    ('inventario.inicial', 1, 'debit',  'posting.inventory',         FALSE, 'costo',      '{descripcion}',              FALSE),
    ('inventario.inicial', 2, 'credit', 'posting.retained_earnings', FALSE, 'costo',      '{descripcion}',              FALSE);

-- Solo donde existen todas las cuentas de la plantilla: una incompleta no cuadraría
-- nunca. Sin ella, la operación dice qué falta asociar.
CREATE TEMPORARY TABLE tmp_125_nuevas AS
SELECT c.id AS company_id, l.use_case
FROM companies c CROSS JOIN (SELECT DISTINCT use_case FROM tmp_125_lineas) l
WHERE NOT EXISTS (SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = l.use_case)
  AND NOT EXISTS (
      SELECT 1 FROM tmp_125_lineas x
      WHERE x.use_case = l.use_case
        AND NOT EXISTS (SELECT 1 FROM company_settings s
                        JOIN accounts a ON a.company_id = s.company_id AND CAST(a.id AS VARCHAR) = s.setting_value
                        WHERE s.company_id = c.id AND s.setting_key = x.clave AND a.allows_entries));

INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT n.company_id, n.use_case, v.name, v.description
FROM tmp_125_nuevas n
JOIN (VALUES
    ('pos.costo_venta',    'Costo de lo vendido', 'Lo vendido deja de ser inventario y pasa a costo. Al anular o devolver se registra al revés.'),
    ('compra.recepcion',   'Entrada de mercadería por compra', 'La mercadería entra al inventario; lo que se debe queda pendiente hasta que llegue la factura.'),
    ('cxp.factura',        'Factura de proveedor', 'Se le debe el total al proveedor: salda la mercadería ya recibida, separa el IVA que se recupera y lo demás va al gasto elegido en la factura.'),
    ('cxp.pago',           'Pago a proveedor', 'Baja lo que se le debe al proveedor y sale el dinero de la caja o el banco del pago.'),
    ('inventario.ajuste',  'Ajuste, conteo o baja de inventario', 'Lo que falta sale del inventario a mermas; lo que sobra entra al inventario y baja las mermas.'),
    ('inventario.inicial', 'Existencia inicial', 'La existencia con la que arranca un producto entra al inventario contra el patrimonio.')
) AS v(use_case, name, description) ON v.use_case = n.use_case;

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, l.pos, l.side, s.setting_value::bigint, l.doc, l.amounts, l.descr, l.cc
FROM tmp_125_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
JOIN tmp_125_lineas l ON l.use_case = n.use_case
JOIN company_settings s ON s.company_id = n.company_id AND s.setting_key = l.clave;

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM tmp_125_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
WHERE NOT EXISTS (
    SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);

DROP TABLE tmp_125_nuevas;
DROP TABLE tmp_125_lineas;
--rollback UPDATE journal_entries SET template_id = NULL WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('pos.costo_venta', 'compra.recepcion', 'cxp.factura', 'cxp.pago', 'inventario.ajuste', 'inventario.inicial')); DELETE FROM posting_rules WHERE use_case IN ('pos.costo_venta', 'compra.recepcion', 'cxp.factura', 'cxp.pago', 'inventario.ajuste', 'inventario.inicial'); DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('pos.costo_venta', 'compra.recepcion', 'cxp.factura', 'cxp.pago', 'inventario.ajuste', 'inventario.inicial')); DELETE FROM journal_templates WHERE use_case IN ('pos.costo_venta', 'compra.recepcion', 'cxp.factura', 'cxp.pago', 'inventario.ajuste', 'inventario.inicial');
