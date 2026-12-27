--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Devolver a bodega el material que el proyecto no usó.
--
-- El gasto solo guardaba el monto: sin la cantidad no se sabe cuánto queda por
-- devolver, ni cuánto descontarle si regresa solo una parte.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:129-project-cost-quantity
--comment: Cuántas unidades de bodega siguen cargadas al proyecto en cada gasto.
ALTER TABLE project_costs ADD COLUMN quantity NUMERIC(14,3);
COMMENT ON COLUMN project_costs.quantity IS
    'Unidades que salieron de bodega y siguen en el proyecto: lo consumido menos lo devuelto. Nulo si el gasto no salió de bodega.';
COMMENT ON COLUMN stock_movements.movement_type IS
    'sale, sale_void, reception, transfer, adjustment, return, return_void, project_consumption, project_return (material que un proyecto devolvió), expiry_writeoff, relocation, clinical_consumption (insumos de una cita), clinical_return (insumos devueltos al reabrir la cita)';

-- Los consumos anteriores. Los de productos con lotes quedan sin cantidad: podían
-- salir de varios lotes en un solo gasto y no se sabría a cuál regresan. Desde
-- ahora cada lote deja su propio gasto.
UPDATE project_costs c SET quantity = -m.quantity
  FROM stock_movements m
 WHERE c.source = 'material' AND m.id = c.ref_id AND m.company_id = c.company_id
   AND m.movement_type = 'project_consumption' AND m.lot_id IS NULL;
--rollback ALTER TABLE project_costs DROP COLUMN quantity;
