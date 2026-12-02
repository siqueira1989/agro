-- Módulo Romaneio — estorno de pagamento com histórico. Até a V37 o estorno APAGAVA o pagamento e as
-- partes; a partir daqui o pagamento é MARCADO como estornado (quando, por quem e por quê) e continua
-- na tabela, mas deixa de contar para romaneio.valor_pago. Um pagamento só pode ser estornado uma vez.
ALTER TABLE romaneio_pagamento
    ADD COLUMN IF NOT EXISTS estornado_em   timestamp,
    ADD COLUMN IF NOT EXISTS estornado_por  varchar(80),
    ADD COLUMN IF NOT EXISTS motivo_estorno varchar(200);

ALTER TABLE romaneio_pagamento
    ADD CONSTRAINT ck_romaneio_pagamento_estorno
    CHECK (estornado_em IS NULL OR (motivo_estorno IS NOT NULL AND btrim(motivo_estorno) <> ''));

COMMENT ON COLUMN romaneio_pagamento.estornado_em IS 'Preenchido = pagamento estornado (não conta para romaneio.valor_pago).';
