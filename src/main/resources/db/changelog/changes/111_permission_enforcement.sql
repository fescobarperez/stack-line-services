--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Permisos del rol aplicados en el backend.
--
-- Hasta ahora los permisos "clave|acción" del rol solo escondían pantallas
-- en el front: la API aceptaba cualquier llamada de un usuario de la
-- empresa. PermissionFilter los hace cumplir, para que ni una llamada
-- directa ni TINO (que actúa con el token del usuario) hagan lo que esa
-- persona no puede hacer en pantalla.
--
-- Se activa por etapas: primero «audit» (deja pasar y anota lo que habría
-- negado), luego «enforce» (403). El modo es por empresa y lo decide
-- Stackline desde la consola; NULL = el modo por defecto del servidor.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:111-permissions-mode
--comment: Modo de los permisos por empresa (audit / enforce).
ALTER TABLE company_subscriptions
    ADD COLUMN permissions_mode VARCHAR(10)
        CONSTRAINT company_subscriptions_permissions_mode_check
        CHECK (permissions_mode IN ('audit', 'enforce'));
--rollback ALTER TABLE company_subscriptions DROP COLUMN permissions_mode;

--changeset erp_maya:111-permission-denials
--comment: Llamadas que el rol no permitía, agrupadas por día, rol y regla.
CREATE TABLE permission_denials (
    id            BIGSERIAL     PRIMARY KEY,
    company_id    BIGINT        NOT NULL REFERENCES companies (id) ON DELETE CASCADE,
    -- Día en hora de Guatemala.
    day           DATE          NOT NULL,
    -- 0 = usuario sin rol. No es FK: si el rol se borra, el registro sigue sirviendo.
    role_id       BIGINT        NOT NULL DEFAULT 0,
    method        VARCHAR(10)   NOT NULL,
    -- Patrón de la regla de PermissionCatalog que decidió (/api/sales/*/void).
    rule          VARCHAR(160)  NOT NULL,
    -- Permisos aceptados, separados por coma; el primero es el de la pantalla dueña.
    required      VARCHAR(500)  NOT NULL,
    -- La llamada la hizo TINO con el token del usuario.
    via_agent     BOOLEAN       NOT NULL DEFAULT FALSE,
    -- true = se respondió 403 (modo enforce); false = solo se anotó (audit).
    enforced      BOOLEAN       NOT NULL,
    hits          INTEGER       NOT NULL DEFAULT 1,
    last_user_id  BIGINT,
    last_path     VARCHAR(300),
    last_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT permission_denials_uk UNIQUE (company_id, day, role_id, method, rule, via_agent, enforced)
);
CREATE INDEX permission_denials_company_day_idx ON permission_denials (company_id, day);
--rollback DROP TABLE permission_denials;
