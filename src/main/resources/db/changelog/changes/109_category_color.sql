--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Color de la categoría: el fondo de su ícono en el punto de venta y en
-- Mantenimientos. Hexadecimal #RRGGBB; NULL deja el ícono sin fondo.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:109-category-color
ALTER TABLE categories ADD COLUMN color VARCHAR(7);
--rollback ALTER TABLE categories DROP COLUMN color;
