--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Personal por WhatsApp y avisos de inventario (fase 4b de insumos).
--
--   users.phone            teléfono del usuario (solo dígitos). Con él TINO
--                          reconoce a quien escribe por el WhatsApp de la
--                          empresa.
--   users.whatsapp_staff   el usuario acepta que TINO lo atienda por
--                          WhatsApp como personal: con SUS permisos (el ERP
--                          le emite a TINO un token corto de ese usuario).
--   users.whatsapp_alerts  el usuario quiere recibir el resumen de alertas
--                          de inventario por WhatsApp.
--   inventory_alert_log    bitácora de los avisos enviados: uno por usuario,
--                          canal y día; evita repetirlos y deja constancia.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:105-users-whatsapp
--comment: Teléfono del usuario y si TINO lo atiende o le avisa por WhatsApp.
ALTER TABLE users
    ADD COLUMN phone           VARCHAR(20),
    ADD COLUMN whatsapp_staff  BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN whatsapp_alerts BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX ix_users_phone ON users (company_id, phone) WHERE phone IS NOT NULL;
--rollback DROP INDEX ix_users_phone; ALTER TABLE users DROP COLUMN whatsapp_alerts, DROP COLUMN whatsapp_staff, DROP COLUMN phone;

--changeset erp_maya:105-inventory-alert-log
--comment: Bitácora de avisos de inventario enviados.
CREATE TABLE inventory_alert_log (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id  BIGINT       NOT NULL REFERENCES companies (id),
    user_id     BIGINT       NOT NULL REFERENCES users (id),
    channel     VARCHAR(20)  NOT NULL,
    sent_on     DATE         NOT NULL,
    status      VARCHAR(12)  NOT NULL,
    attempts    INT          NOT NULL DEFAULT 0,
    summary     VARCHAR(500),
    error       VARCHAR(500),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ,
    CONSTRAINT ck_inventory_alert_log_status CHECK (status IN ('enviado', 'fallido')),
    CONSTRAINT uq_inventory_alert_log UNIQUE (company_id, user_id, channel, sent_on)
);
--rollback DROP TABLE inventory_alert_log;
