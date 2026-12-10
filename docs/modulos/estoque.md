# Módulo Estoque (movimentação de insumos)

**Objetivo:** entradas e saídas de insumos, saldo e trava de estoque insuficiente.
**Menu:** Configuração → Estoque de Insumos

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerEstoque.java` — URL `/ControllerEstoque` |
| DAO | `Model/Dao/EstoqueMovimentoDAO.java`, `Model/Dao/EstoqueInsuficienteException.java` |
| Model | `EstoqueMovimento.java` (usa também `Insumo` e `Parceiro`) |
| View | `view/admin/estoque.jsp`, **parte de movimentação e saldo** |
| JS | `main.js` → seção `MÓDULO ESTOQUE DE INSUMOS`, funções de entrada/saída (chamadas a `/ControllerEstoque`) |

**Ações:** `entrada`, `saida`.

## Banco
- `estoque_movimento` (V11); lê `insumo` e `parceiro`.

## Dependências
- **Insumo**: mesma tela e mesmo trecho do JS.
- **Diário de Campo**: dá baixa de estoque ao lançar insumos e usa `EstoqueInsuficienteException`.
- **Colheita**: o estoque de produto colhido é outro conceito (`colheita_lote`) — não misturar.

## Pendências
- [ ] Correções do teste E2E de 09/12 aguardam build, deploy e reteste do Gerente (nada copiado para o target).
- [ ] —

## Histórico
- 2026-12-10 (E2E 09/12, bug 2): nome do insumo com `render.text()`, onclick de Movimentações só com id, selects/tabela de movimentos escapados (`insEsc`). Feito pela sessão de cadastros (ver ficha Insumo).
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
- 2026-12-10 — Correções do teste E2E de 09/12 (bug 22): data inválida em entrada/saída → 400 "Data inválida" (antes 500); `?idinsumo=` não numérico → 400. XSS: unidade do insumo escapada (`insEsc`) e ids do `onclick` passados por Number().
