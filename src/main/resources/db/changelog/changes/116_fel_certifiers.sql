--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Registro de certificadores FEL, administrado desde la consola.
--
-- Hasta ahora cada empresa elegía su certificador y escribía su usuario y su
-- contraseña en Configuración → FEL / SAT del ERP. Eso pasa a la consola de
-- Stackline: aquí se registran los certificadores y a cada empresa se le
-- asigna uno, igual que con los proveedores de IA.
--
-- La asignación sigue en company_fel_settings, una fila por empresa: provider
-- guarda el código del certificador ('simulado' = ninguno). Lo que cada
-- empresa ya tenía se conserva.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:116-fel-certifiers
--comment: Certificadores que el sistema sabe llamar, con su dirección por ambiente.
CREATE TABLE fel_certifiers (
    id         BIGSERIAL    PRIMARY KEY,
    -- Integración programada en el ERP (FelSettingsService.INTEGRADOS). No cambia.
    code       VARCHAR(20)  NOT NULL UNIQUE,
    name       VARCHAR(80)  NOT NULL,
    test_url   VARCHAR(300) NOT NULL,
    prod_url   VARCHAR(300) NOT NULL,
    -- Inactivo no se puede asignar. No se desactiva mientras una empresa lo use.
    active     BOOLEAN      NOT NULL DEFAULT TRUE,
    updated_by VARCHAR(120),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_fel_certifier_code CHECK (code <> 'simulado')
);
--rollback DROP TABLE fel_certifiers;

--changeset erp_maya:116-seed-digifact
--comment: Digifact, el único integrado hoy, con las direcciones que estaban en application.properties.
INSERT INTO fel_certifiers (code, name, test_url, prod_url, updated_by)
VALUES ('digifact', 'Digifact',
        'https://testnucgt.digifact.com/api',
        'https://nucgt.digifact.com/gt.com.apinuc/api',
        'Sistema');
--rollback DELETE FROM fel_certifiers WHERE code = 'digifact';

--changeset erp_maya:116-company-fel-assignment
--comment: El certificador de la empresa sale del registro, y se guarda quién lo asignó.
ALTER TABLE company_fel_settings DROP CONSTRAINT ck_fel_provider;
ALTER TABLE company_fel_settings ADD COLUMN updated_by VARCHAR(120);
COMMENT ON COLUMN company_fel_settings.provider IS
    'Código del certificador asignado desde la consola (fel_certifiers.code); simulado = ninguno.';
--rollback ALTER TABLE company_fel_settings DROP COLUMN updated_by;
--rollback ALTER TABLE company_fel_settings ADD CONSTRAINT ck_fel_provider CHECK (provider IN ('simulado', 'digifact'));
