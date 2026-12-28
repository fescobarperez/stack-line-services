--liquibase formatted sql

--changeset erp_maya:132-user-tours-inventario
--comment: Los recorridos de la sección Inventario no les salen solos a quienes ya usaban el sistema.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, r.tour, u.company_id, 'previous'
FROM users u CROSS JOIN (VALUES ('inventory'), ('rawmaterials'), ('variants'), ('stockcount'), ('uom'), ('purchases'), ('transfers')) AS r (tour)
ON CONFLICT (user_id, tour) DO NOTHING;
--rollback DELETE FROM user_tours WHERE tour IN ('inventory', 'rawmaterials', 'variants', 'stockcount', 'uom', 'purchases', 'transfers') AND status = 'previous';
