--liquibase formatted sql

--changeset erp_maya:138-user-tours-contabilidad
--comment: Los recorridos de la sección Contabilidad no les salen solos a quienes ya usaban el sistema.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, r.tour, u.company_id, 'previous'
FROM users u
CROSS JOIN (VALUES ('accounting'), ('postingtemplates'), ('costcenters'), ('presupuestos'), ('ledger'), ('financials'), ('banks'), ('bankrec')) AS r (tour)
ON CONFLICT (user_id, tour) DO NOTHING;
--rollback DELETE FROM user_tours WHERE tour IN ('accounting', 'postingtemplates', 'costcenters', 'presupuestos', 'ledger', 'financials', 'banks', 'bankrec') AND status = 'previous';
