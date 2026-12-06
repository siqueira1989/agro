-- =====================================================================
-- V40 — Escala 5x2, jornada por vigência e trabalho em folga (CLT)
--
-- Pedido do usuário (06/12/2026), adequação à EC 141/2026:
--   * parametro_jornada: teto semanal e divisor da hora por data de vigência.
--       - até 14/12/2026: 44 h / divisor 220
--       - a partir de 15/12/2026: 42 h / divisor 210
--       - a partir de 15/12/2027: 40 h / divisor 200
--     AS DATAS E OS DIVISORES PRECISAM SER VALIDADOS PELO JURÍDICO/CONTADOR
--     (as fontes divergem em 1 dia: 15 ou 16/12; texto do Decreto 13.173/2026
--     não foi lido; não foi verificada regra específica para trabalhador rural).
--   * escala_clt: cabeçalho da escala por colaborador (FIXA = 2 dias fixos;
--     ROTATIVA = revezamento, dias gravados em escala_clt_dia).
--   * escala_clt_dia: dia a dia TRABALHO|FOLGA (gerado ou ajustado à mão).
--   * ponto_eletronico: trabalho_em_folga + motivo (EXTRA | PRODUCAO).
-- Idempotente.
-- =====================================================================

BEGIN;

CREATE TABLE IF NOT EXISTS parametro_jornada (
    vigencia_inicio              date          PRIMARY KEY,
    horas_semanais               numeric(5,2)  NOT NULL,
    divisor_mensal               numeric(6,2)  NOT NULL,
    max_dias_consecutivos        smallint      NOT NULL DEFAULT 5,
    domingo_folga_a_cada_semanas smallint      NOT NULL DEFAULT 3,
    descricao                    varchar(200),
    criado_em                    timestamp     NOT NULL DEFAULT now(),
    CONSTRAINT ck_pj_horas   CHECK (horas_semanais > 0 AND horas_semanais <= 44),
    CONSTRAINT ck_pj_divisor CHECK (divisor_mensal > 0),
    CONSTRAINT ck_pj_maxdias CHECK (max_dias_consecutivos BETWEEN 1 AND 6),
    CONSTRAINT ck_pj_domingo CHECK (domingo_folga_a_cada_semanas BETWEEN 1 AND 52)
);

COMMENT ON TABLE parametro_jornada IS
  'Jornada vigente por data (vigência mais recente <= data). Datas/divisores a validar pelo jurídico/contador.';
COMMENT ON COLUMN parametro_jornada.domingo_folga_a_cada_semanas IS
  'Provisório (a validar pelo jurídico): ao menos 1 domingo de folga a cada N domingos.';

INSERT INTO parametro_jornada
    (vigencia_inicio, horas_semanais, divisor_mensal, max_dias_consecutivos, domingo_folga_a_cada_semanas, descricao)
VALUES
    ('2000-01-01', 44.00, 220.00, 5, 3, 'Jornada de 44 h semanais (vigente até 14/12/2026)'),
    ('2026-12-15', 42.00, 210.00, 5, 3, 'EC 141/2026 — teto de 42 h a partir de 15/12/2026 (validar com jurídico/contador)'),
    ('2027-12-15', 40.00, 200.00, 5, 3, 'EC 141/2026 — teto de 40 h a partir de 15/12/2027 (validar com jurídico/contador)')
ON CONFLICT (vigencia_inicio) DO NOTHING;

CREATE TABLE IF NOT EXISTS escala_clt (
    id_escala        serial       PRIMARY KEY,
    idpessoa         integer      NOT NULL,
    modo             varchar(8)   NOT NULL,
    folga1           smallint,
    folga2           smallint,
    turma            varchar(60),
    vigencia_inicio  date         NOT NULL,
    vigencia_fim     date,
    criado_em        timestamp    NOT NULL DEFAULT now(),
    criado_por       integer,
    CONSTRAINT ck_escala_modo   CHECK (modo IN ('FIXA','ROTATIVA')),
    CONSTRAINT ck_escala_folgas CHECK (
        (modo = 'FIXA' AND folga1 BETWEEN 1 AND 7 AND folga2 BETWEEN 1 AND 7 AND folga1 < folga2)
     OR (modo = 'ROTATIVA' AND folga1 IS NULL AND folga2 IS NULL)),
    CONSTRAINT ck_escala_vigencia CHECK (vigencia_fim IS NULL OR vigencia_fim >= vigencia_inicio)
);
COMMENT ON COLUMN escala_clt.folga1 IS 'Dia da semana ISO (1=segunda ... 7=domingo) — só no modo FIXA.';

CREATE INDEX IF NOT EXISTS idx_escala_clt_pessoa ON escala_clt (idpessoa, vigencia_inicio);
CREATE INDEX IF NOT EXISTS idx_escala_clt_turma  ON escala_clt (turma);

CREATE TABLE IF NOT EXISTS escala_clt_dia (
    idpessoa  integer     NOT NULL,
    data      date        NOT NULL,
    tipo      varchar(8)  NOT NULL,
    turma     varchar(60),
    origem    varchar(8)  NOT NULL DEFAULT 'GERADA',
    PRIMARY KEY (idpessoa, data),
    CONSTRAINT ck_escala_dia_tipo   CHECK (tipo IN ('TRABALHO','FOLGA')),
    CONSTRAINT ck_escala_dia_origem CHECK (origem IN ('GERADA','MANUAL'))
);
CREATE INDEX IF NOT EXISTS idx_escala_dia_data ON escala_clt_dia (data);

ALTER TABLE ponto_eletronico
    ADD COLUMN IF NOT EXISTS trabalho_em_folga boolean     NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS motivo_folga      varchar(10);

ALTER TABLE ponto_eletronico DROP CONSTRAINT IF EXISTS ck_ponto_motivo_folga;
ALTER TABLE ponto_eletronico ADD CONSTRAINT ck_ponto_motivo_folga CHECK (
    (trabalho_em_folga = false AND motivo_folga IS NULL)
 OR (trabalho_em_folga = true  AND motivo_folga IN ('EXTRA','PRODUCAO')));

COMMIT;
