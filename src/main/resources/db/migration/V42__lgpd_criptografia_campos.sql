-- =====================================================================
-- V42 — LGPD: suporte a criptografia de campos sensíveis em repouso
--
-- A aplicação passa a gravar cifrados com AES-256-GCM, no formato
-- "enc:<idChave>:<base64url>":
--   * CNPJ e inscrição estadual (parceiros);
--   * CEP, complemento, logradouro e bairro (pessoas, parceiros, áreas);
--   * CPF/CNPJ e IE do produtor (áreas de produção);
--   * documentos do transporte no romaneio (transportadora, CPF/CNH do motorista);
--   * dados bancários de pagamentos (folha e romaneio).
-- Isso exige:
--   1. colunas largas o bastante para o texto cifrado;
--   2. índice cego (HMAC-SHA256) do CNPJ para busca/unicidade;
--   3. selo de integridade (GMAC) no livro de pagamentos.
--
-- Cidade/município e UF continuam em claro (baixa identificabilidade e
-- usados em relatórios). Valores financeiros continuam NUMERIC em claro
-- porque são somados no SQL; são protegidos pelo selo, pela redação de
-- logs e por TLS.
--
-- Os valores existentes continuam legíveis (a aplicação aceita texto puro
-- legado). Com as chaves configuradas, o Bootstrap cifra os dados antigos
-- no próximo boot (Security.MigracaoCriptografia; desligável com
-- seguranca.cifrarDadosNoBoot=false).
--
-- ALTER COLUMN TYPE em "pessoa"/"pessoacnpj" propaga para as tabelas filhas
-- (pessoafisica, funcionario*, parceiro) por herança. Apenas alarga
-- colunas: não há perda de dados. Idempotente.
-- =====================================================================

BEGIN;

-- Endereço de pessoas (funcionários e parceiros)
ALTER TABLE pessoa ALTER COLUMN cep         TYPE VARCHAR(255);
ALTER TABLE pessoa ALTER COLUMN complemento TYPE VARCHAR(400);

-- CNPJ / inscrição estadual
ALTER TABLE pessoacnpj ALTER COLUMN cnpjpessoacnpj              TYPE VARCHAR(255);
ALTER TABLE pessoacnpj ALTER COLUMN inscricaoestadualpessoacnpj TYPE VARCHAR(255);
ALTER TABLE pessoacnpj ADD COLUMN IF NOT EXISTS cnpj_bidx VARCHAR(64);
COMMENT ON COLUMN pessoacnpj.cnpj_bidx IS
    'LGPD: índice cego HMAC-SHA256 do CNPJ normalizado (busca por igualdade sem expor o CNPJ)';

-- Índices não são herdados: cria na tabela efetivamente consultada
CREATE INDEX IF NOT EXISTS idx_parceiro_cnpj_bidx ON parceiro (cnpj_bidx);

-- Endereço do parceiro (V36)
ALTER TABLE parceiro ALTER COLUMN logradouro TYPE VARCHAR(400);
ALTER TABLE parceiro ALTER COLUMN bairro     TYPE VARCHAR(255);

-- Endereço e documentos do produtor nas áreas de produção (V35)
ALTER TABLE areaproducao ALTER COLUMN cep                TYPE VARCHAR(255);
ALTER TABLE areaproducao ALTER COLUMN complemento        TYPE VARCHAR(400);
ALTER TABLE areaproducao ALTER COLUMN logradouro         TYPE VARCHAR(400);
ALTER TABLE areaproducao ALTER COLUMN bairro             TYPE VARCHAR(255);
ALTER TABLE areaproducao ALTER COLUMN cpf_cnpj_produtor  TYPE VARCHAR(255);
ALTER TABLE areaproducao ALTER COLUMN inscricao_estadual TYPE VARCHAR(255);

-- Romaneio: documentos do transporte (V37) e pagamento em cheque (V33)
ALTER TABLE romaneio ALTER COLUMN transportadora_doc TYPE VARCHAR(255);
ALTER TABLE romaneio ALTER COLUMN motorista_cpf      TYPE VARCHAR(255);
ALTER TABLE romaneio ALTER COLUMN motorista_cnh      TYPE VARCHAR(255);
ALTER TABLE romaneio_pagamento ALTER COLUMN banco         TYPE VARCHAR(255);
ALTER TABLE romaneio_pagamento ALTER COLUMN numero_cheque TYPE VARCHAR(255);

-- Dados bancários e selo de integridade dos pagamentos da folha
ALTER TABLE pagamento ALTER COLUMN banco     TYPE VARCHAR(400);
ALTER TABLE pagamento ALTER COLUMN agencia   TYPE VARCHAR(255);
ALTER TABLE pagamento ALTER COLUMN conta     TYPE VARCHAR(255);
ALTER TABLE pagamento ALTER COLUMN chave_pix TYPE VARCHAR(400);
ALTER TABLE pagamento ADD COLUMN IF NOT EXISTS selo_integridade VARCHAR(255);
COMMENT ON COLUMN pagamento.selo_integridade IS
    'LGPD/integridade: selo AES-GMAC sobre favorecido, período, valor, forma, dados bancários e data';

COMMIT;
