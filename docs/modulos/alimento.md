# Módulo Alimento

**Objetivo:** cadastro dos alimentos/culturas (tipo de planta) e das classificações aceitas por cada um.
**Menu:** Produção → Alimento

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerAlimento.java` — URL `/ControllerAlimento` |
| DAO | `Model/Dao/AlimentoDAO.java`, `Model/Dao/AlimentoClassificacaoDao.java` |
| Model | `Alimento.java`, `AlimentoClassificacao.java` (`Produto.java` existe, sem uso em controller) |
| View | `alimento.jsp`, `AtualizacaoAlimento.jsp` |
| JS | `main.js` → seção `MÓDULO ALIMENTO` + blocos `alimento.jsp`, `AtualizacaoAlimento.jsp` |

**Ações:** `create`, `update`, `delete`, `atualizacaoalimentoclassificacao`, `atualizacaoalimentoclassificacaomodal`, `salvarclassificacoesalimentomodal`.

## Banco
- `alimento`, `alimentoclassificacao` (FK para `classificacao`).

## Dependências
- **Classificação**: lê `ClassificacaoDAO` (não editar aqui — é do módulo Classificação).
- **Área de Produção**: `quadra` referencia o alimento plantado.
- **Safra, Diário de Campo, Colheita**: fazem join com `alimento`.

## Pendências
- [ ] —

## Histórico
- 2026-12-10 (E2E 09/12, bugs 2/10/23): removida a ação `delete` do `ControllerAlimento` (era cópia do Classificação e apagava a CLASSIFICAÇÃO com o mesmo id; a tela não usa) — agora cai em "Ação inválida" (400). JSON malformado ou sem `acao` → 400. Lista e tabela de classificações do alimento com `render.text()`; selects de classificação montados com `.text()`. Sessão de correções do Gerente.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
