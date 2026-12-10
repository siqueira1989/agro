# Módulo Insumo

**Objetivo:** cadastro de insumos (defensivos, adubos etc.) com categoria, unidade, embalagem e fornecedor.
**Menu:** Configuração → Estoque de Insumos (tela compartilhada com o módulo Estoque)

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerInsumo.java` — URL `/ControllerInsumo` |
| DAO | `Model/Dao/InsumoDAO.java` |
| Model | `Insumo.java`, `CategoriaInsumo.java`, `UnidadeMedida.java` |
| View | `view/admin/estoque.jsp`, **só a parte de cadastro de insumos** |
| JS | `main.js` → seção `MÓDULO ESTOQUE DE INSUMOS`, funções do cadastro de insumo (chamadas a `/ControllerInsumo`) |

**Ações:** `create`, `update`, `delete`, `dados`, `fornecedores`.

## Banco
- `insumo`: migrações V11 (estoque), V25 (dose/embalagem), V26 (quantidade direta de adubo).

## Dependências
- **Estoque** divide a mesma tela e o mesmo trecho do JS — coordenar mudanças em `estoque.jsp`.
- **Parceiro**: fornecedor (`ParceiroDAO`).
- **Diário de Campo**: `diario_insumo` consome insumos (dose, unidade) — mudança em unidade/dose afeta o cálculo do diário.

## Pendências
- [x] V25 e V26 commitadas (9f04351).
- [ ] Entrada de estoque (módulo Estoque) ainda usa só o saco do cadastro como atalho; se o mesmo adubo chegar em sacos de pesos diferentes, avaliar um seletor de saco na Entrada.

## Histórico

- 2026-12-10 (E2E 09/12, bugs 2/21/23): nome único entre os ativos fora de EMBALAGEM (mesmo critério do índice `uq_insumo_nome_ativo` da V43): create, update e reativação checam antes (`InsumoDAO.existeNomeAtivo`) e respondem 400; o erro de ativar agora mostra a mensagem do servidor. Lista com `render.text()` no nome; botão Movimentações passa só o id (`verMovimentosPorId`); selects e tabela de movimentos escapados (`insEsc`). JSON malformado → 400. Sessão de correções do Gerente.
- 2026-10-22 — Adubo (grandeza Massa): o campo livre "Peso do saco" vira o seletor "A granel / Saco 5, 10, 25 ou 50 kg" (`#insSacoAdubo`). O valor é em kg e é convertido para a unidade do insumo ao salvar (saco de 50 kg num adubo em T → `peso_embalagem` 0,05). Adubo a granel usa a unidade Tonelada. Defensivo continua com o campo livre. Sem mudança de banco no `insumo`.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-11-02 — **Categoria EMBALAGEM (V34, módulo Embalagem):** `CategoriaInsumo.EMBALAGEM` e unidade `CX` (grandeza UNIDADE) em `UnidadeMedida`. Filtro "Embalagens" e rótulo no `estoque.jsp`/`main.js` (`badgeCategoriaInsumo`, `UNIDADES_POR_GRANDEZA`). Insumo EMBALAGEM é criado só pela página Embalagens (`EmbalagemDAO`); `ControllerInsumo` recusa criar EMBALAGEM e trocar a categoria de/para EMBALAGEM. Entradas e saídas no Estoque funcionam igual.
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
