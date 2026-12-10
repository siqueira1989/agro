# Correções do teste ponta a ponta — 10/12/2026

Base: `docs/RELATORIO_TESTE_E2E_2026-12-09.docx`. As correções foram feitas por três sessões de módulo (RH, Cadastros, Produção) e pela Gerência Geral (núcleo e banco).
Depois veio o build (`mvnw clean package`) e o deploy no Tomcat local. O reteste foi feito pela API (curl com a sessão do admin) e pelas telas no Chrome (login admin/123456).

## Resultado do reteste

| # | Bug | Correção | Reteste |
|---|---|---|---|
| 1 | Qualquer usuário logado era admin | `AuthFilter`: só o nível ADMIN tem acesso (outro nível recebe 403 e a sessão é encerrada); `LoginServlet` recusa o login | Login de parceiro no Chrome mostra "Seu usuário não tem acesso ao sistema administrativo." (403) ✅ |
| 2 | XSS armazenado nas listas | `render.text()` e escape em todas as seções do `main.js`; `<` e `>` recusados no nome da classificação | `<img onerror>` gravado direto no banco aparece como texto e não executa; o servidor recusa com 400 ✅ |
| 3 | Criptografia LGPD desligada | Chaves geradas em `agro.properties` (dev); migração de cifragem rodou no boot | Log: "Criptografia de campos ativa (AES-256-GCM)"; 185 linhas cifradas e seladas ✅ |
| 4 | Botão Ativar/Desativar parceiro dava 404 | URL com `AGRO_CTX` | Pela tela: POST 200, parceiro 92 desativado e reativado ✅ |
| 5 | Readmissão com salário 0 | Lê e valida salário e carga (ou copia do vínculo anterior); sincroniza `funcionarioclt` | Id 144 readmitido: vínculo 75 com R$ 2.450, 8 h/dia; `funcionarioclt` = 2.450 ✅ |
| 6 | Falta aceita em dia com ponto | Recusa nos dois sentidos | 400 "Há registro de ponto em 2026-11-10…" ✅ |
| 7 | "2.50" virava 250 | `parseBRL` aceita os dois formatos | Grava 2.50 ✅ |
| 8 | Pagamento acima do líquido / "BITCOIN" | Lista fechada de formas; teto = líquido − já pago (acima disso, 409 + confirmação de adiantamento) | BITCOIN → 400; 99.999 → 409 com líquido 1.800 ✅ |
| 9 | Vales sem regra | `Service/ValeRegras` nos 4 perfis | Vale descontado → 400; vale de diarista para CLT → 400; tipo XYZ → 400; pessoa inexistente → 404 ✅ |
| 10 | "Excluir alimento" apagava classificação | Ação removida | 400 "Ação inválida" ✅ |
| 12 | Diário com 30 h no dia | Limite de 16 h por pessoa/dia, somando outros diários | Conferido no código e pela sessão de Produção (não retestado aqui) |
| 13 | Parceiro sem validação | CNPJ (dígitos e duplicado), nome, e-mail, "S/N" | CNPJ inválido, sem CNPJ e e-mail ruim → 400; "S/N" → 200 ✅ |
| 14 | Unidade "kWh" → 500 | V43 amplia para varchar(10) + validação | "kWh" gravado ✅ |
| 15 | Despesa em uso → 500; negativos | Checa uso; recusa negativos | Pela sessão (javac + revisão) |
| 16–18 | CPF inválido, CLT sem salário, nascimento futuro | Validação no servidor | CPF inválido, CLT sem salário e nascimento em 2030 → 400 ✅ |
| 19 | Safra com talhão de outra área | Confere área do talhão | Pela sessão |
| 20 | Área com números negativos / alimento inexistente → 500 | Validação → 400 | Pela sessão |
| 21 | Insumo com nome duplicado | Checagem + índice único (V43) | Pela sessão + índice criado ✅ |
| 22 | Regras de negócio viravam 500 | Viram 400 com mensagem | Finalizar diário concluído → 400; data de estoque inválida → 400; jornada > 16 h → 400 ✅ |
| 23 | JSON malformado mostrava a pilha do Tomcat | try/catch → 400 nos controllers + `erro.jsp` genérica no `web.xml` | `{x` → 400 JSON ✅ |
| 25 | `periodo=undefined` / `resumo=null` | 400 no servidor; o JS só chama com id/período válidos | Os dois → 400 ✅ |
| 26 | Saída antes da entrada | Exige `noturno:true` | Pela sessão |
| 27 | `area=5 OR 1=1` ignorado | 400 | 400 ✅ |
| 28 | `catch` que engolia SQLException | Propaga | Pela sessão |
| 29 | `funcionarioclt.salariomensal` desatualizado | Sincroniza na readmissão e no reajuste; o DAO lê do vínculo ativo | Confirmado no id 144 ✅ |
| P1 | PDF do romaneio 3,7–5,6 s | Fontes em memória (static) | 1º PDF 1,9 s; depois 0,24–0,28 s ✅ |
| P2 | `TO_CHAR` em filtros de mês | Intervalo de datas (vale, falta, ponto, empreita, produção, diário) | Perfis abrem sem erro ✅ |
| P4/P3 | 17 FKs sem índice; tabelas sem PK | Migração **V43** (17 índices, PK em parceiro/pessoafisica/pessoacnpj/alimento) | Aplicada e registrada no boot ✅ |
| P7 | Gerar folha N+1 | Consulta agregada + `addBatch` | Pela sessão |

**Bug novo achado no reteste e corrigido:** desligar um vínculo com data anterior à admissão dava 500 (restrição `ck_vinculo_periodo`). Agora responde 400 com a mensagem (`ControllerCLT.handleDesligarVinculo`). A tela de login também passou a mostrar a mensagem do servidor nos erros 401/403 (antes: "Erro de conexão").

**Telas:** 13 telas abertas no Chrome após o deploy (classificação, despesas, alimento, parceiro, colaboradores, perfis CLT/diarista, ponto, áreas, safra, estoque, colheita, romaneio): nenhum erro de JavaScript no console.

## Pendente (não corrigido nesta rodada)

- **Bug 11:** hora em feriado como extra 100% — depende do contador (pendência em `clt.md`).
- **Bug 31:** processamento da colheita orquestrado pelo navegador — mover para uma transação no servidor (pendência em `colheita.md`).
- **Admissão no `ControllerFuncionario`:** deveria chamar `FuncionarioCLTDAO.sincronizarComVinculoAtivo`. O `DiarioCampoDAO` (~linha 1308) ainda lê `funcionarioclt.salariomensal` direto.
- **"S/N" no número do parceiro** é gravado como 0 (coluna inteira).
- **P3 médio prazo:** trocar a herança de pessoa por tabela única + FKs reais.
- **P5:** gatilho `chk_func_exist` por linha.
- **P6:** paginação no servidor.
- **P8:** `pg_stat_statements` — exige `shared_preload_libraries` e reinício do PostgreSQL.
- **CSP (Content-Security-Policy):** não ligada, porque as telas usam `onclick` inline; exige refatoração.
- **Produção:** configurar as chaves LGPD fora do WAR (`AGRO_ENC_KEYS`/`AGRO_SECRETS_FILE`) e `AGRO_ENC_REQUIRED=true`.

## Dados criados no reteste (mantidos)

- Parceiro 192 "Comprador Reteste" (login `parcrt`, nível parceiro — usado para testar o bloqueio).
- Despesa "Energia reteste" (kWh, 2,50).
- CLT 144: vínculo 74 desligado em 08/12 e vínculo 75 aberto em 09/12 (R$ 2.450).
- A classificação de teste com `<img onerror>` foi removida.

## Chaves de criptografia (dev)

Ficam em `src/main/resources/agro.properties` (fora do git), com cópia em `C:\Users\lucia\agro-backup-chaves\chaves-lgpd-dev.properties`. **Sem essas chaves, os dados cifrados do banco de dev ficam ilegíveis.**
