-- =====================================================================
-- V43 — Ajustes de banco do teste ponta a ponta de 09/12/2026
--
-- 1) Índices nas 17 chaves estrangeiras que não tinham índice (P4).
--    Evitam varredura completa nos JOINs e no DELETE/UPDATE da tabela-mãe.
-- 2) Chave primária nas tabelas da herança de pessoa/produto que não tinham
--    (parceiro, pessoafisica, pessoacnpj, alimento) (P3, curto prazo).
--    PK em tabela-mãe não vale para as filhas; cada tabela recebe a sua.
-- 3) despesascusto.unidadedespesascustos varchar(2) → varchar(10)
--    ("kWh", "mês" davam erro 500) (bug 14).
-- 4) Nome de insumo único entre os ativos, exceto EMBALAGEM, que é gerado
--    pelo módulo Embalagem a partir do nome da embalagem (bug 21).
-- Idempotente.
-- =====================================================================
BEGIN;

-- 1) Índices de FK
CREATE INDEX IF NOT EXISTS idx_despesascusto_id_area_producao   ON despesascusto (id_area_producao);
CREATE INDEX IF NOT EXISTS idx_despesascusto_id_alimento        ON despesascusto (id_alimento);
CREATE INDEX IF NOT EXISTS idx_alimentoclassificacao_idproduto  ON alimentoclassificacao (idproduto);
CREATE INDEX IF NOT EXISTS idx_alimentoclassificacao_idclassif  ON alimentoclassificacao (idclassificacao);
CREATE INDEX IF NOT EXISTS idx_quadra_id_alimento               ON quadra (id_alimento);
CREATE INDEX IF NOT EXISTS idx_diario_insumo_id_insumo          ON diario_insumo (id_insumo);
CREATE INDEX IF NOT EXISTS idx_safra_id_cultura_principal       ON safra (id_cultura_principal);
CREATE INDEX IF NOT EXISTS idx_diario_despesa_iddespesascusto   ON diario_despesa (iddespesascusto);
CREATE INDEX IF NOT EXISTS idx_colheita_lote_id_cultura         ON colheita_lote (id_cultura);
CREATE INDEX IF NOT EXISTS idx_colheita_proc_emb_iddespesa      ON colheita_processamento_embalagem (iddespesascusto);
CREATE INDEX IF NOT EXISTS idx_embalagem_id_area_producao       ON embalagem (id_area_producao);
CREATE INDEX IF NOT EXISTS idx_romaneio_id_area                 ON romaneio (id_area);
CREATE INDEX IF NOT EXISTS idx_romaneio_id_quadra               ON romaneio (id_quadra);
CREATE INDEX IF NOT EXISTS idx_romaneio_id_alimento             ON romaneio (id_alimento);
CREATE INDEX IF NOT EXISTS idx_romaneio_item_idclassificacao    ON romaneio_item (idclassificacao);
CREATE INDEX IF NOT EXISTS idx_romaneio_despesa_iddespesascusto ON romaneio_despesa (iddespesascusto);
CREATE INDEX IF NOT EXISTS idx_romaneio_pag_item_idpagamento    ON romaneio_pagamento_item (idpagamento);

-- 2) PK nas tabelas da herança que não tinham
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'parceiro'::regclass AND contype = 'p') THEN
        ALTER TABLE parceiro ADD CONSTRAINT parceiro_pkey PRIMARY KEY (idpessoa);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'pessoafisica'::regclass AND contype = 'p') THEN
        ALTER TABLE pessoafisica ADD CONSTRAINT pessoafisica_pkey PRIMARY KEY (idpessoa);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'pessoacnpj'::regclass AND contype = 'p') THEN
        ALTER TABLE pessoacnpj ADD CONSTRAINT pessoacnpj_pkey PRIMARY KEY (idpessoa);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'alimento'::regclass AND contype = 'p') THEN
        ALTER TABLE alimento ADD CONSTRAINT alimento_pkey PRIMARY KEY (idproduto);
    END IF;
END $$;

-- 3) Unidade de despesa
ALTER TABLE despesascusto ALTER COLUMN unidadedespesascustos TYPE varchar(10);

-- 4) Nome de insumo único (ativos, fora EMBALAGEM)
CREATE UNIQUE INDEX IF NOT EXISTS uq_insumo_nome_ativo
    ON insumo (lower(trim(nome)))
    WHERE situacao AND categoria <> 'EMBALAGEM';

COMMIT;
