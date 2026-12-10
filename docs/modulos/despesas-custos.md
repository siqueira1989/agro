# Módulo Despesas e Custos

**Objetivo:** cadastro das despesas/custos (fixos e variáveis) usados nos lançamentos do Diário de Campo e no custo da safra.
Desde a V28 também guarda o **preço da caixa de colheita, por alimento e por área de produção** (embalagens saíram na V39: moram no módulo Embalagem).
**Menu:** Configuração → Custos e Despesas

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/DespesasCustosServlet.java` — URL `/DespesasCustosServlet` |
| DAO | `Model/Dao/DespesasCustosDAO.java` |
| Model | `Model/Model/DespesasCustos.java` (`LancamentoDespesasCustos.java` existe, mas nenhum controller usa); lê `Model/Model/TipoCaixa.java` (sugestões de código) |
| View | `view/admin/despesascustos.jsp` |
| JS | `main.js` → seção `MÓDULO DESPESAS E CUSTOS` + bloco `despesascustos.jsp` do `$(document).ready` |

**Ações:** `create`, `update`, `delete`, `registrarPrecoCaixa`. GET = lista; GET `romaneio`, `precoCaixa`, `tiposCaixa`.

## Banco
- `despesascusto`: coluna `classificacao` FIXO/VARIAVEL (V23, CHECK `ck_despesascusto_classificacao`).
- **V28** (`V28__despesascusto_preco_caixa.sql`):
  - `categoria varchar(20) NOT NULL DEFAULT 'GERAL'` — CHECK `ck_despesascusto_categoria` em `GERAL | CAIXA_COLHEITA` (até a V39 incluía `EMBALAGEM`). Registros antigos = `GERAL`.
  - `id_alimento` → `alimento(idproduto)`, `id_area_producao` → `areaproducao(idareaproducao)`, `tipo_caixa varchar(30)` — todos NULL em `GERAL`.
  - CHECK `ck_despesascusto_caixa_completa`: categoria ≠ GERAL ⇒ os três obrigatórios (tipo não vazio).
  - Índice único parcial `ux_despesascusto_preco_caixa (categoria, id_alimento, id_area_producao, tipo_caixa) WHERE categoria <> 'GERAL'` — é a chave do upsert.
  - `tipo_caixa`: `CONTENTOR` para `CAIXA_COLHEITA` (vazio ⇒ `CONTENTOR`; aceita código `[A-Z0-9_]{1,30}`). Sugestões = enum `TipoCaixa`.
  - Caixas gravadas pelo `registrarPrecoCaixa` saem com unidade `un`, classificação `VARIAVEL`, tipo "Caixa colheita".
- **V39** (`V39__despesascusto_remove_embalagem.sql`): **categoria `EMBALAGEM` removida** (obsoleta desde 2026-11-02; o preço de embalagem mora no módulo Embalagem, V34). Recriado `ck_despesascusto_categoria` só com `GERAL | CAIXA_COLHEITA`. `ck_despesascusto_caixa_completa` e o índice único parcial não dependiam de EMBALAGEM e ficaram como estão. Antes da migração: 0 registros EMBALAGEM e 0 `colheita_processamento_embalagem` apontando para um.
- **V32** (`V32__despesascusto_forma_calculo_romaneio.sql`) — despesas de venda do Romaneio:
  - `forma_calculo varchar(20) NOT NULL DEFAULT 'FIXO'` — CHECK `ck_despesascusto_forma_calculo` em `FIXO | PERCENTUAL_VENDA | POR_CAIXA`.
    - `FIXO`: `valordespesascustos` = valor em R$.
    - `PERCENTUAL_VENDA`: `valordespesascustos` = **percentual sobre a venda bruta** (18 = 18%). O servlet exige 0–100.
    - `POR_CAIXA`: `valordespesascustos` = R$ por caixa/embalagem vendida.
  - `aplica_romaneio boolean NOT NULL DEFAULT false` — a despesa aparece no Romaneio.
  - Dados iniciais (só se a descrição ainda não existisse; `GERAL`, `VARIAVEL`, tipo "Venda", `aplica_romaneio = true`): "Comissão de venda" (`PERCENTUAL_VENDA`, 18, unidade `%`), "Frete por embalagem" (`POR_CAIXA`, 0, `cx`), "Vale (adiantamento motorista/frete)" (`FIXO`, 0, `un`). Na base local ficaram com ids 22, 23 e 24.
  - O custo da embalagem no Romaneio (caixas × preço de compra) **não** vem daqui: vem do módulo Embalagem (V34).

## Dependências
- **Diário de Campo**: `diario_despesa` referencia `despesascusto`; `DiarioCampoDAO` lê esta tabela. A lista (GET sem parâmetros) **só ganhou campos** (ver abaixo) — nada foi renomeado/removido.
- **Safra (resumo financeiro)** soma essas despesas via Diário.
- **Diário de Campo (onda 2)** — preço da caixa de colheita (`CAIXA_COLHEITA`/`CONTENTOR`) e **Colheita e Estoque (onda 3)** — embalagens do embalador (`EMBALAGEM`) consumiam o contrato abaixo — a parte de embalagem foi removida na V39.
- **Romaneio (onda B)** — lê as despesas de venda (`aplica_romaneio = true`) pelo contrato V32 abaixo.

### Contrato V32 — despesas de venda do Romaneio

**Bean `DespesasCustos`:** `formaCalculo` (String, padrão `"FIXO"`; constantes `FORMA_FIXO`, `FORMA_PERCENTUAL_VENDA`, `FORMA_POR_CAIXA`, `isFormaCalculoValida`) e `aplicaRomaneio` (boolean). Os dois aparecem em **todas** as respostas que trazem o registro (lista, `?romaneio=1`, `precoCaixa`) — só acrescentam campos.

**DAO:** `listarRomaneio([Connection c])` → `List<DespesasCustos>` com `aplica_romaneio = true`, ordem por descrição. A versão com `Connection` roda na transação do chamador.

**Endpoint:** `GET /DespesasCustosServlet?romaneio=1`
```json
{"ok":true,"msg":"","target":"page","despesas":[
  {"iddespesascusto":22,"despesascusto":"Comissão de venda","unidadedespesascustos":"%","valordespesascustos":18,
   "tipodespesascustos":"Venda","classificacao":"VARIAVEL","categoria":"GERAL",
   "formaCalculo":"PERCENTUAL_VENDA","aplicaRomaneio":true},
  {"iddespesascusto":23,"despesascusto":"Frete por embalagem",...,"formaCalculo":"POR_CAIXA",...},
  {"iddespesascusto":24,"despesascusto":"Vale (adiantamento motorista/frete)",...,"formaCalculo":"FIXO",...}]}
```
Lista vazia ⇒ `msg` "Nenhuma despesa marcada para o Romaneio.". Erro ⇒ 500 com código do `LogUtil`.

**Como o Romaneio calcula (sugestão):** `FIXO` → valor; `PERCENTUAL_VENDA` → venda bruta × valor / 100; `POR_CAIXA` → nº de caixas × valor. Como `classificacao` = `VARIAVEL`, o Romaneio pode oferecer o valor do cadastro como sugestão editável.

**create/update:** parâmetros opcionais `formaCalculo` (`FIXO|PERCENTUAL_VENDA|POR_CAIXA`) e `aplicaRomaneio` (`true|false|1|on`). No `create`, ausentes ⇒ `FIXO`/`false`; no `update`, ausentes ⇒ **mantêm** o valor gravado (callers antigos não apagam a configuração). Forma inválida ou percentual fora de 0–100 ⇒ 400.

### Contrato V28 — preço de caixa de colheita (EMBALAGEM removida na V39)

**Fluxo esperado:** buscar → se não encontrou, pedir o valor ao usuário → registrar (upsert) → usar o `iddespesascusto` devolvido.

**DAO (`Model.Dao.DespesasCustosDAO`)** — cada método tem versão com `Connection` como 1º parâmetro, que **não** abre/comita/fecha (roda na transação do chamador, ex.: `TransacaoUtil`):

| Método | Retorno |
|---|---|
| `buscarPrecoCaixa([Connection c,] String categoria, int idAlimento, int idArea, String tipoCaixa)` | `DespesasCustos` ou `null` |
| `registrarPrecoCaixa([Connection c,] String categoria, int idAlimento, int idArea, String tipoCaixa, String descricao, BigDecimal valor)` | `int iddespesascusto` (insere ou atualiza o valor) |
| `static normalizarTipoCaixa(String)` | código normalizado ("Plástico 20" → `PLASTICO_20`), `null` se vazio |

Regras (valem para DAO e endpoints):
- `categoria` só `CAIXA_COLHEITA` (case-insensitive; `EMBALAGEM` ⇒ 400 desde a V39). `tipoCaixa` vazio ⇒ `CONTENTOR`.
- `tipoCaixa` é normalizado (sem acento, maiúsculas, espaço/hífen → `_`) tanto na busca quanto no registro.
- `valor` > 0 (até 99.999.999,99). `descricao` vazia ⇒ gerada ("Caixa Contentor - CAQUI RAMA FORTE - SS"); num registro existente, descrição vazia **preserva** a atual.
- Violação de regra ⇒ `IllegalArgumentException` com mensagem pronta para o usuário (alimento/área inexistente, código inválido, valor ≤ 0). `SQLException` propaga.

**Bean `DespesasCustos` (campos novos no JSON — Gson omite os nulos, então registros `GERAL` só ganham `categoria`):**
`categoria`, `idAlimento`, `idAreaProducao`, `tipoCaixa`, e só-leitura (JOIN) `nomeAlimento` (`alimento.nomeproduto`), `nomeArea` (`propriedadeareaproducao`), `siglaArea`.

**Endpoints (`/DespesasCustosServlet`):**

`GET ?precoCaixa=1&categoria=CAIXA_COLHEITA&idAlimento=1&idArea=2&tipoCaixa=CONTENTOR`
```json
{"ok":true,"msg":"Preço encontrado.","target":"page","encontrado":true,
 "registro":{"iddespesascusto":6,"despesascusto":"Contentor caqui rama forte SS","unidadedespesascustos":"un",
   "valordespesascustos":3.5,"tipodespesascustos":"Caixa colheita","classificacao":"VARIAVEL",
   "categoria":"CAIXA_COLHEITA","idAlimento":1,"idAreaProducao":2,"tipoCaixa":"CONTENTOR",
   "nomeAlimento":"CAQUI RAMA FORTE","nomeArea":"Sitio Silas","siglaArea":"SS"}}
```
Não encontrado: `{"ok":true,"encontrado":false,"msg":"Preço não cadastrado para este alimento/área/tipo.","target":"page"}` (HTTP 200).

`GET ?tiposCaixa=1` → `{"ok":true,"tipos":[{"codigo":"CONTENTOR","rotulo":"Caixa Contentor","cargo":"Colhedor"}, ...]}` (sugestões do enum).

`POST acao=registrarPrecoCaixa&categoria=CAIXA_COLHEITA&idAlimento=1&idArea=2&tipoCaixa=CONTENTOR&valor=3,50[&descricao=...][&target=idDoAlerta]`
```json
{"ok":true,"msg":"Preço atualizado com sucesso!","target":"page","id":7,"registro":{...}}
```
`msg` = "Preço registrado com sucesso!" quando inseriu. `valor` aceita `3,50`, `1.234,56` ou `3.50`. `target` opcional (padrão `page`) para o chamador indicar o alerta da sua tela.

Erros: HTTP 400 `{"ok":false,"msg":"<regra>","target":...}` (ex.: `idAlimento e idArea são obrigatórios.`, `Categoria deve ser CAIXA_COLHEITA.`, `Área de produção não encontrada.`); HTTP 500 com código do `LogUtil`.

`POST acao=create` aceita, opcionalmente, `categoria`, `idAlimento`, `idArea`, `tipoCaixa` (tela de cadastro); recusa (400) se a chave já existir — o upsert é só no `registrarPrecoCaixa`. `update` não altera categoria/alimento/área/tipo.

## Pendências
- [ ] Modal de **atualização** não permite trocar categoria/alimento/área/tipo (só descrição, unidade, valor, tipo, classificação). Para mudar a chave: excluir e recadastrar.
- [x] Dados de teste (ids 6, 7, 9, 10 e 16) apagados em 2026-10-25 pelo Gerente Geral, a pedido do usuário.

- [ ] (fora do módulo, só registro) `ProducaoCaixaDAO.SQL_EMBALAGENS` (Perfil Produção) ainda faz `LEFT JOIN despesascusto` por `colheita_processamento_embalagem.iddespesascusto` para pegar o nome da embalagem. Não depende da categoria e, sem registros EMBALAGEM, só devolve `nome` nulo; o nome correto agora vem de `embalagem` (`idembalagem`). Levar à conversa do Perfil Produção se quiser trocar.

## Histórico

- 2026-12-10 (E2E 09/12, bugs 2/7/14/15): colunas de texto com `render.text()` (XSS). `parseBRL` aceita "2,50", "1.234,56" e "2.50" (antes "2.50" virava 250); valor negativo → 400. Unidade até 10 caracteres (servidor, JS e `maxlength` do `despesascustos.jsp`; a coluna vira varchar(10) na V43 do Gerente). Excluir despesa usada em `diario_despesa` → 400 com aviso (`DespesasCustosDAO.contarUsoNoDiario`; FK 23503 também vira 400). Sessão de correções do Gerente.
- 2026-12-02 — **V39**: removida a categoria `EMBALAGEM` (CHECK recriado com `GERAL | CAIXA_COLHEITA`; 0 registros afetados). Código removido: `listarEmbalagens` (DAO), GET `?embalagens=1`, `CATEGORIA_EMBALAGEM` (bean), suporte a EMBALAGEM em `registrarPrecoCaixa`/`validarCategoriaCaixa`/`tipoCaixaPadrao` e no JS (`dcRotuloCategoria`, `alternarCamposCaixaDespesasCustos`). Grep antes: nenhum uso fora do módulo (o `?embalagens=1` da Colheita é do `ControllerColheita`). Verificado no navegador após o build do Romaneio: cadastro GERAL e CAIXA_COLHEITA pela tela (select só com Geral/Caixa de colheita), `?precoCaixa=` encontrado e não encontrado, EMBALAGEM rejeitada com 400 em `precoCaixa`, `registrarPrecoCaixa` e `create`; `?romaneio=1` intacto. Registros de teste apagados.
- 2026-09-07 — corrigido update sempre bloqueado; adicionada classificação Fixo/Variável (V23).
- 2026-11-02 — **V32** (pacote Romaneio, onda A): `forma_calculo` (FIXO / PERCENTUAL_VENDA / POR_CAIXA) e `aplica_romaneio`, com 3 despesas de venda iniciais (Comissão 18%, Frete por embalagem, Vale). DAO `listarRomaneio`, GET `?romaneio=1`; create/update aceitam os campos novos. Tela: "Forma de cálculo" + "Usar no Romaneio" nos dois modais (prefixo do valor muda para `%` ou `R$/cx`), coluna Cálculo com badge Romaneio e valor exibido como `18,00 %` ou `R$ x /cx`. Categoria `EMBALAGEM` retirada do select (obsoleta; o preço passa para o cadastro de embalagens da Colheita). Verificado no navegador: cadastro, edição, validação do percentual, update antigo sem os campos novos preservando-os e GET `?romaneio=1`. Registro de teste apagado.
- 2026-10-25 — **V28**: categoria GERAL/CAIXA_COLHEITA/EMBALAGEM + alimento/área/tipo de caixa com chave única parcial; DAO `buscarPrecoCaixa`/`registrarPrecoCaixa` (upsert)/`listarEmbalagens` (com e sem `Connection`); endpoints `precoCaixa`, `embalagens`, `tiposCaixa`, `registrarPrecoCaixa`; tela com campo Categoria (Alimento, Área, Tipo de caixa com "Outro (digitar)") e coluna Categoria. Botões Editar/Excluir passam só o id (antes embutiam textos do banco no `onclick`). Verificado no navegador e via fetch.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
