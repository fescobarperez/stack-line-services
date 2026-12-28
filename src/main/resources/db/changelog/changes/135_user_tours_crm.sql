--liquibase formatted sql

--changeset erp_maya:135-user-tours-crm
--comment: Los recorridos de la sección CRM no les salen solos a quienes ya usaban el sistema.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, r.tour, u.company_id, 'previous'
FROM users u CROSS JOIN (VALUES ('clients'), ('loyalty'), ('cxc'), ('cxp')) AS r (tour)
ON CONFLICT (user_id, tour) DO NOTHING;
--rollback DELETE FROM user_tours WHERE tour IN ('clients', 'loyalty', 'cxc', 'cxp') AND status = 'previous';
