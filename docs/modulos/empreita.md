# Módulo Perfil Empreita

**Objetivo:** perfil do funcionário por empreita: lançamentos de serviço por empreitada e vales.
**Menu:** RH → Perfis e Fechamento (Empreita)

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerEmpreita.java` — URL `/ControllerEmpreita` |
| DAO | `Model/Dao/LancamentoEmpreitaDAO.java` |
| Model | `FuncionarioEmpreita.java`, `LancamentoEmpreita.java` |
| View | `view/admin/perfilEmpreita.jsp` |
| JS | `main.js` → seção `MÓDULO EMPREITA` |

**Ações:** `addlancamento`, `editlancamento`, `removelancamento`, `registrarvale`, `excluirvale`, `marcarvaledescontado`.

## Banco
- `lancamento_empreita` (V6); usa `vale_funcionario`, `vinculo_empregaticio`.

## Dependências
- `ValeFuncionarioDAO`, `VinculoDAO`, `FuncionarioDAO` são compartilhados.
- **Diário de Campo** lê o valor da empreita para o custo.
- **Pagamento** (modal incluído no perfil).

## Pendências
- [ ] —

## Histórico
- 2026-12-10 — **Teste E2E 09/12/2026:** bug 9 — vales só para EMPREITA existente, `tipovale` da lista fechada, exclusão/baixa só de vale de empreita, DESCONTADO não é excluído (`Service/ValeRegras`). P2 — lançamentos do mês por intervalo de datas. Bug 25 — perfil com período inválido → 400. XSS: descrição da empreita escapada. Não testado no navegador.

- 2026-12-06 — Padronização visual: botão "Marcar descontado" da lista de vales passou a usar `btn-acao btn-acao-ativar` (antes `btn-outline-success`). Só classe CSS; sem mudança de lógica.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
- 2026-12-06: botões de ação em barras e seções passaram a sólidos (Gerente)
