--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Recuperar la contraseña usa el mismo enlace de un solo uso que la activación
-- de cuenta (080). `kind` los distingue: el de activación solo sirve a un
-- usuario invitado; el de recuperación, a uno activo.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:128-user-invitations-kind
--comment: Tipo de enlace: activation (los que ya existen) o reset (recuperar la contraseña).
ALTER TABLE user_invitations ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'activation'
    CONSTRAINT ck_user_invitations_kind CHECK (kind IN ('activation', 'reset'));
--rollback DELETE FROM user_invitations WHERE kind = 'reset'; ALTER TABLE user_invitations DROP COLUMN kind;
