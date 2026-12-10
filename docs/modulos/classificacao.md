# Módulo Classificação

**Objetivo:** cadastro dos padrões de classificação de qualidade dos alimentos (ex.: Extra, Primeira).
**Menu:** Configuração → Classificação

## Escopo (arquivos que esta conversa pode editar)
| Camada | Arquivo |
|---|---|
| Controller | `src/main/java/Controller/ClassificacaoServlet.java` — URL `/ClassificacaoServlet` |
| DAO | `src/main/java/Model/Dao/ClassificacaoDAO.java` |
| Model | `src/main/java/Model/Model/Classificacao.java` |
| View | `src/main/webapp/view/admin/classificacao.jsp` |
| JS | `main.js` → seção `MÓDULO CLASSIFICAÇÃO` + bloco `/* ========== classificacao.jsp ========== */` do `$(document).ready` |

**Ações (POST `acao`):** `create`, `update`, `delete`. GET = lista.

## Banco
- `classificacao` (`idclassificacao` PK, `classificacao varchar(50) NOT NULL`) — sem UNIQUE.
- Lê `alimentoclassificacao` para bloquear exclusão de classificação em uso.
- Não confundir com a coluna `despesascusto.classificacao` (FIXO/VARIAVEL), que é do módulo Despesas e Custos.

## Dependências
- **Alimento** usa esta tabela: `ControllerAlimento` chama `ClassificacaoDAO`; `AlimentoClassificacaoDao` faz join com `classificacao`. Mudou o JSON ou a tabela → avisar a conversa do Alimento.

## Pendências
- [x] Nome com apóstrofo quebra os botões e permite XSS — corrigido em 2026-12-10 (E2E bug 2).
- [ ] Duplicidade: sem `trim`, comparação sensível a maiúsculas, sem UNIQUE no banco.
- [x] Sem validação de tamanho (> 50 caracteres) — corrigido em 2026-12-10.
- [ ] `id` não numérico → 500 em vez de 400; mensagem de exclusão vaga e sem acento.

## Histórico

- 2026-12-10 (E2E 09/12, bug 2 — XSS armazenado): coluna com `render.text()`; botões passam só o id e o nome sai do cache (`_clCache`, `abrir...ClassificacaoPorId`). `ClassificacaoServlet` faz trim e recusa `<`/`>` e nome > 50 no create/update (400). Sessão de correções do Gerente.
- 2026-08-29 — auditoria: conexões em try-with-resources e exceções propagadas no DAO.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
