# Módulo Perfil Diarista

**Objetivo:** perfil do diarista: valor da diária, presenças e vales.
**Menu:** RH → Perfis e Fechamento (Diarista)

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerDiarista.java` — URL `/ControllerDiarista` |
| DAO | `Model/Dao/FuncionarioDiaristaDAO.java` |
| Model | `FuncionarioDiarista.java` |
| View | `view/admin/perfilDiarista.jsp` |
| JS | `main.js` → seção `MÓDULO DIARISTA` |

**Ações:** `atualizardiaria`, `marcarpresenca`, `removerpresenca`, `registrarvale`, `excluirvale`, `marcarvaledescontado`.

## Banco
- `funcionariodiarista`; usa `ponto_eletronico` (presença), `vale_funcionario`, `vinculo_empregaticio`.

## Dependências
- Usa `PontoEletronicoDAO`, `ValeFuncionarioDAO`, `VinculoDAO` (compartilhados com **CLT**, **Ponto**, **Empreita**, **Produção** — não alterar assinatura sem avisar).
- **Diário de Campo** lê o valor da diária para o custo.
- **Pagamento** (modal incluído no perfil).

## Pendências
- [ ] —

## Histórico

- 2026-12-06 — Padronização visual: botão "Marcar descontado" da lista de vales passou a usar `btn-acao btn-acao-ativar` (antes `btn-outline-success`). Só classe CSS; sem mudança de lógica.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-06: padronização dos botões de editar/visualizar/excluir (Gerente)
- 2026-12-06: botões de ação em barras e seções passaram a sólidos (Gerente)
