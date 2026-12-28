--liquibase formatted sql

--changeset erp_maya:133-user-tours-analisis
--comment: Los recorridos de la sección Análisis no les salen solos a quienes ya usaban el sistema.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, r.tour, u.company_id, 'previous'
FROM users u CROSS JOIN (VALUES ('reports'), ('quotes'), ('projects'), ('promotions')) AS r (tour)
ON CONFLICT (user_id, tour) DO NOTHING;
--rollback DELETE FROM user_tours WHERE tour IN ('reports', 'quotes', 'projects', 'promotions') AND status = 'previous';
