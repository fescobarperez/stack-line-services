--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Certificador FEL por empresa: con quién certifica y con qué credencial.
--
-- Tabla propia por la misma razón que company_mail_settings: la contraseña
-- no puede ir en company_settings, cuyo GET devuelve todos los valores, ni
-- en `companies`, que se serializa a la interfaz.
--
-- A diferencia del correo, la contraseña se guarda CIFRADA (AES-GCM con la
-- clave CREDENTIALS_KEY del servidor; ver CredentialCipher). Con ella se
-- certifican facturas a nombre de la empresa.
--
-- La serie, la resolución y el plazo de anulación siguen en company_settings:
-- no son secretos.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:110-company-fel-settings
--comment: Certificador FEL por empresa, uno a uno.
CREATE TABLE company_fel_settings (
    company_id   BIGINT        PRIMARY KEY REFERENCES companies (id) ON DELETE CASCADE,
    -- simulado = la certificación local de siempre, sin certificador real.
    provider     VARCHAR(20)   NOT NULL DEFAULT 'simulado',
    environment  VARCHAR(12)   NOT NULL DEFAULT 'pruebas',
    username     VARCHAR(120),
    password_enc VARCHAR(1000),
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_fel_provider CHECK (provider IN ('simulado', 'digifact')),
    CONSTRAINT ck_fel_environment CHECK (environment IN ('pruebas', 'produccion'))
);
COMMENT ON COLUMN company_fel_settings.password_enc IS
    'Contraseña del certificador cifrada con CREDENTIALS_KEY (formato v1:base64). '
    'Nunca sale por la API: el endpoint expone solo hasPassword.';
--rollback DROP TABLE company_fel_settings;

--changeset erp_maya:110-migrate-fel-digifact
--comment: Quien ya había elegido Digifact en el formulario viejo conserva usuario y ambiente.
-- Solo Digifact: los demás certificadores del formulario anterior nunca se
-- integraron. Las claves viejas de company_settings se dejan como estaban.
INSERT INTO company_fel_settings (company_id, provider, environment, username)
SELECT p.company_id,
       'digifact',
       CASE WHEN e.setting_value = 'produccion' THEN 'produccion' ELSE 'pruebas' END,
       NULLIF(trim(u.setting_value), '')
  FROM company_settings p
  LEFT JOIN company_settings e ON e.company_id = p.company_id AND e.setting_key = 'fel.environment'
  LEFT JOIN company_settings u ON u.company_id = p.company_id AND u.setting_key = 'fel.user'
 WHERE p.setting_key = 'fel.provider'
   AND lower(trim(p.setting_value)) = 'digifact'
   AND NOT EXISTS (SELECT 1 FROM company_fel_settings f WHERE f.company_id = p.company_id);
--rollback DELETE FROM company_fel_settings;
