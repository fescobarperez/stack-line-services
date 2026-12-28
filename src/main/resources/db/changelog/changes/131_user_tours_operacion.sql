--liquibase formatted sql

--changeset erp_maya:131-user-tours-operacion
--comment: Los recorridos de Dashboard, Facturación, Devoluciones y Caja no les salen solos a quienes ya usaban el sistema.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, r.tour, u.company_id, 'previous'
FROM users u CROSS JOIN (VALUES ('dashboard'), ('billing'), ('returns'), ('cash')) AS r (tour)
ON CONFLICT (user_id, tour) DO NOTHING;
--rollback DELETE FROM user_tours WHERE tour IN ('dashboard', 'billing', 'returns', 'cash') AND status = 'previous';
