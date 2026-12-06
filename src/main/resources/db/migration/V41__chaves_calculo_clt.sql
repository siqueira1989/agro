-- =====================================================================
-- V41 — Chaves de cálculo do módulo CLT (reversíveis sem build)
--
-- Aplicadas por RECOMENDAÇÃO do Gerente Geral, autorizadas pelo usuário em 06/12/2026;
-- DEPENDEM DE VALIDAÇÃO DO CONTADOR antes do uso. Para voltar ao comportamento anterior:
--   domingo_regra = LEGADO, divisor_modo = FIM_MES, validacao_sem_escala = NAO.
-- Alteráveis na tela Escalas CLT → Jornada por vigência (vale em até 30 s, sem reiniciar).
-- Idempotente.
-- =====================================================================
BEGIN;

CREATE TABLE IF NOT EXISTS parametro_folha_chave (
    chave          varchar(60)  PRIMARY KEY,
    valor          varchar(30)  NOT NULL,
    descricao      varchar(300),
    atualizado_em  timestamp    NOT NULL DEFAULT now(),
    atualizado_por integer
);

INSERT INTO parametro_folha_chave (chave, valor, descricao) VALUES
 ('domingo_regra', 'ESCALA',
  'ESCALA: CLT com escala só paga 100% no domingo trabalhado em dia de FOLGA da escala (domingo de trabalho = dia normal). LEGADO: regra anterior (domingo sem folga compensatória na semana = 100%). Sem escala sempre vale a regra anterior.'),
 ('divisor_modo', 'DIA',
  'DIA: a hora de cada dia trabalhado usa o divisor da vigência daquela data (mês de transição pro rata). FIM_MES: um divisor só, o da vigência do último dia do período.'),
 ('validacao_sem_escala', 'SIM',
  'SIM: CLT sem escala também recebe alertas (confirmação) de teto semanal, intrajornada e interjornada no ponto. NAO: sem escala não é validado.')
ON CONFLICT (chave) DO NOTHING;

COMMIT;
