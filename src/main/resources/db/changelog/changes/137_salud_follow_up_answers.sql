--liquibase formatted sql

--changeset erp_maya:137-salud-follow-up-answers
--comment: Cada vez que el paciente cuenta cómo sigue queda escrita aparte, con su fecha y por dónde lo dijo.
-- Antes solo cabía la última: anotar otra vez, o contestar un botón de
-- WhatsApp, borraba lo que ya había contado. salud_follow_ups.feeling* sigue
-- siendo la última respuesta. Es dato clínico: lo ve quien tiene clinical_record.
CREATE TABLE salud_follow_up_answers (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id   BIGINT       NOT NULL REFERENCES companies (id),
    follow_up_id BIGINT       NOT NULL REFERENCES salud_follow_ups (id) ON DELETE CASCADE,
    source       VARCHAR(10)  NOT NULL,
    feeling      VARCHAR(10)  NOT NULL,
    note         VARCHAR(500),
    created_by   BIGINT       REFERENCES users (id),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_salud_fu_answer_source CHECK (source IN ('recepcion', 'tino')),
    CONSTRAINT ck_salud_fu_answer_feeling CHECK (feeling IN ('mejor', 'igual', 'peor'))
);
CREATE INDEX ix_salud_fu_answers ON salud_follow_up_answers (follow_up_id, id);
-- Las que ya había. No se guardaba por dónde llegaron: el botón de WhatsApp
-- nunca trae nota y solo sale si se mandó el recordatorio.
INSERT INTO salud_follow_up_answers (company_id, follow_up_id, source, feeling, note, created_at)
SELECT company_id, id, CASE WHEN reminder_status = 'enviado' AND feeling_note IS NULL THEN 'tino' ELSE 'recepcion' END,
       feeling, feeling_note, COALESCE(feeling_at, now())
FROM salud_follow_ups
WHERE feeling IS NOT NULL;
--rollback DROP TABLE salud_follow_up_answers;
