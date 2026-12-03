--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Saldo a favor (anticipo) en la Caja de la clínica (fase 5, mejora 2).
--
-- El anticipo se factura al recibirlo (SAT lo pide así). Al aplicarlo en la
-- Caja, la factura sale solo por el resto: lo aplicado va como descuento de
-- los renglones, con su propio origen para no mezclarlo con los descuentos
-- manuales ni con las promociones.
--
--   sale_items.discount_source        + 'anticipo'
--   salud_charge_groups.credit_amount lo que se pagó con saldo a favor
--                                     (total del cobro = factura + saldo)
--   salud_settings.apply_credit_default  la Caja propone aplicar el saldo
--                                     a favor cuando el paciente lo tiene
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:107-discount-source-anticipo
--comment: El descuento de un renglón puede venir de un anticipo aplicado.
ALTER TABLE sale_items DROP CONSTRAINT ck_sale_items_discount_source;
ALTER TABLE sale_items ADD CONSTRAINT ck_sale_items_discount_source
    CHECK (discount_source IN ('none', 'promo', 'manual', 'anticipo'));
--rollback ALTER TABLE sale_items DROP CONSTRAINT ck_sale_items_discount_source; ALTER TABLE sale_items ADD CONSTRAINT ck_sale_items_discount_source CHECK (discount_source IN ('none', 'promo', 'manual'));

--changeset erp_maya:107-charge-groups-credit
--comment: Lo pagado con saldo a favor en un cobro de la Caja de la clínica.
ALTER TABLE salud_charge_groups
    ADD COLUMN credit_amount NUMERIC(12, 2) NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_salud_cgroups_credit CHECK (credit_amount >= 0 AND credit_amount <= total);
--rollback ALTER TABLE salud_charge_groups DROP CONSTRAINT ck_salud_cgroups_credit, DROP COLUMN credit_amount;

--changeset erp_maya:107-settings-apply-credit
--comment: La Caja de la clínica propone aplicar el saldo a favor.
ALTER TABLE salud_settings ADD COLUMN apply_credit_default BOOLEAN NOT NULL DEFAULT TRUE;
--rollback ALTER TABLE salud_settings DROP COLUMN apply_credit_default;
