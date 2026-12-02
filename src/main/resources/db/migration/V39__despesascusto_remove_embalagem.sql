-- Despesas/Custos — remove a categoria EMBALAGEM (obsoleta desde 2026-11-02: o preço de embalagem
-- mora no módulo Embalagem, V34, insumo com estoque). Conferido antes: nenhum registro com
-- categoria = 'EMBALAGEM' e nenhuma colheita_processamento_embalagem apontando para um.
--
-- Só o CHECK de categoria cita EMBALAGEM. O CHECK de obrigatoriedade (ck_despesascusto_caixa_completa,
-- "categoria = 'GERAL' OR ...") e o índice único parcial (WHERE categoria <> 'GERAL') não dependem
-- dela e continuam valendo para CAIXA_COLHEITA.

ALTER TABLE despesascusto DROP CONSTRAINT ck_despesascusto_categoria;
ALTER TABLE despesascusto
    ADD CONSTRAINT ck_despesascusto_categoria
    CHECK (categoria IN ('GERAL', 'CAIXA_COLHEITA'));

COMMENT ON COLUMN despesascusto.categoria IS 'GERAL | CAIXA_COLHEITA. CAIXA_COLHEITA exige id_alimento, id_area_producao e tipo_caixa. (EMBALAGEM removida na V39.)';
COMMENT ON COLUMN despesascusto.tipo_caixa IS 'Código da caixa de colheita: CONTENTOR.';
