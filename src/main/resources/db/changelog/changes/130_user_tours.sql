--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Recorridos guiados: la primera vez que alguien abre una pantalla, Tino le
-- enseña a usarla.
--
-- Se guarda por usuario y no en el navegador: quien ya lo vio no lo vuelve a
-- ver al entrar desde otra computadora.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:130-user-tours
--comment: Qué recorridos ya vio cada usuario. Sin fila, todavía no lo ha visto.
CREATE TABLE user_tours (
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    tour       VARCHAR(40) NOT NULL,
    company_id BIGINT      NOT NULL REFERENCES companies (id),
    version    INTEGER     NOT NULL DEFAULT 1 CHECK (version > 0),
    status     VARCHAR(20) NOT NULL
        CONSTRAINT ck_user_tours_status CHECK (status IN ('completed', 'skipped', 'previous')),
    last_step  VARCHAR(40),
    seen_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, tour)
);
COMMENT ON COLUMN user_tours.tour IS 'La pantalla que enseña, con el nombre de su ruta: pos, cash…';
COMMENT ON COLUMN user_tours.version IS
    'La versión que vio. Si la pantalla cambia mucho se sube la del recorrido y vuelve a salir una vez.';
COMMENT ON COLUMN user_tours.status IS
    'completed (lo terminó), skipped (lo omitió) o previous (ya usaba el sistema antes de que existiera el recorrido)';
COMMENT ON COLUMN user_tours.last_step IS 'En qué paso lo omitió. Nulo si lo terminó.';
--rollback DROP TABLE user_tours;

--changeset erp_maya:130-user-tours-previous
--comment: Quien ya usaba el sistema no necesita que le salga solo el del Punto de venta; lo tiene en el botón de ayuda.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, 'pos', u.company_id, 'previous' FROM users u;
--rollback DELETE FROM user_tours WHERE tour = 'pos' AND status = 'previous';
