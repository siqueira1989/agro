# Módulo Safra

**Objetivo:** safras por área de produção (talhões vinculados, período, status) e resumo financeiro com rateio de custo por talhão.
**Menu:** Produção → Safra

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerSafra.java` — URL `/ControllerSafra` |
| DAO | `Model/Dao/SafraDAO.java` |
| Model | `Safra.java`, `SafraTalhao.java` |
| View | `safra.jsp`, `resumoSafra.jsp` |
| JS | `main.js` → seções `MÓDULO SAFRA` e `RESUMO FINANCEIRO DA SAFRA` |

**Ações:** `create`, `update`, `status`.

## Banco
- `safra`, `safra_talhao` (V16 safra, V17 diário com safra obrigatória, V18 `safra.id_area_producao`).
- Lê `areaproducao`, `quadra`, `alimento`, `diario_campo` (custos).

## Dependências
- **Diário de Campo**: todo diário pertence a uma safra; `ControllerDiarioCampo` usa `SafraDAO`. Mudança em período/status/trava afeta o lançamento do diário.
- **Área de Produção**, **Alimento**.
- **Romaneio** (desde 2026-11-02): o Resumo lê `romaneio` (somas por `id_safra`/`id_quadra`, sem os CANCELADO). Se a tabela não existir, o Resumo segue funcionando, com `temRomaneio=false`. Mudar nomes de colunas ou status no Romaneio exige ajustar `SafraDAO.receitasPorQuadra`.

## Regras
- **Sobreposição (desde 2026-12-02):** um talhão não pode estar em duas safras PLANEJADA/EM_ANDAMENTO com períodos que se cruzam (início ≤ fim da outra E fim ≥ início da outra). Vale no create, no update (a própria safra não conta) e na ação `status` ao voltar para PLANEJADA/EM_ANDAMENTO. Resposta: HTTP 400 com "O talhão X já está na safra 'Y' (dd/mm/aaaa a dd/mm/aaaa)". **FINALIZADA não conta**: uma safra encerrada trava lançamentos e o `resolverSafra` já prefere as abertas, então uma safra nova pode começar antes do fim nominal de uma já finalizada. Pelo mesmo motivo, gravar uma safra como FINALIZADA não é bloqueado. As gravações são serializadas com `pg_advisory_xact_lock`. Implementação em `SafraDAO.validarSobreposicao`.
- **Resolução da safra do Diário:** `resolverSafra` ordena por status (EM_ANDAMENTO > PLANEJADA > FINALIZADA) e desempata por `idsafra`.

## Pendências
- [ ] Correções do teste E2E de 09/12 aguardam build, deploy e reteste do Gerente (nada copiado para o target).
- [x] Coluna "Diferença" neutra quando o lançado é R$ 0,00 e só há atividades em andamento (feito em 2026-10-25).
- [ ] Dados da Safra id 2: quadras 3 e 5 têm atividades EM_ANDAMENTO a finalizar no Diário de Campo (ação do usuário, não de código).
- [x] Bloqueio de safras sobrepostas implementado em 2026-12-02 (ver Histórico e Regras). Testado pelo Gerente no navegador do app depois do build das 19:05 (a extensão do Chrome estava desconectada). Passou: criar sobreposta no talhão Silas Sabia SS → recusada com a mensagem certa; criar em período livre (2019) → aceita; editar a própria safra → aceita; editar até sobrepor → recusada. A safra de teste (id 7) foi apagada.
- [ ] Safra 4: o talhão "Silas Sabia SS" tem área 0 ha, por isso o "Custo por ha" aparece R$ 0,00. É dado do módulo Área de Produção.
- [x] Mensagem de erro antiga no modal: agora `sfSalvar` limpa o alerta a cada tentativa (2026-12-02).
- [x] Reteste das receitas com romaneio real feito pelo Gerente em 2026-11-02 (teste integrado): bruta R$ 5.050, despesas R$ 1.289, líquida R$ 3.761, resultado R$ 2.761 (margem 73,41%), "Tudo recebido" após 2 pagamentos. Nomes das colunas da V33 conferem.

## Histórico
- 2026-08-25 — cadastro por área (todas as quadras), resumo com filtro por alimento e datas em formato BR.
- 2026-10-22 — Resumo: tabela de rateio autoexplicativa sem mudar a regra de cálculo. Colunas renomeadas ("Custo dividido (por nº de plantas)", "Custo lançado no Diário") com tooltip; nova coluna "Diferença" (lançado − dividido, verde/vermelho, total no rodapé); badge "N em andamento (R$ Y)" e "Sem lançamentos"; linha de total pendente do filtro; nota sobre Despesas Fixas (só quando > 0). JSON `?resumo=`: cada item de `rateio` ganhou `qtdPendentes` e `valorPendente` (PLANEJADA/EM_ANDAMENTO no período; `SafraDAO.pendenciasTalhao`). Textos do banco escapados (`rsEsc`).
- 2026-10-25 — Verificação de ponta a ponta (pedido do Gerente). Passou: listagem; criar/editar (safra de teste id 5, em 2020, depois apagada); validação de campos obrigatórios e de data final < inicial; ação `status` (válido e inválido); `resolver` (quadra 9 → safra 4, quadra 1 → safra 2, data fora do período → vazio); resumo das safras 2 e 4 (cards, composição = 100%, soma do rateio = custo total, Diferença, badges, filtro por alimento, nota de Despesas Fixas quando > 0). Corrigido: Diferença neutra ("—", cinza, fora do total) quando o lançado é 0 e há atividades em andamento.
- 2026-12-02 — Bloqueio de safras sobrepostas (ver Regras), com `SobreposicaoException` → 400. `definirStatus` passou a rodar em transação com a mesma validação. `resolverSafra` ganhou desempate por `idsafra`. `ControllerSafra`: os erros de área inválida e de sobreposição mostram a mensagem ao usuário (antes, área inválida mostrava só o código do log). Modal: limpa o erro anterior e rola o alerta para a vista, mantendo os campos. Levantamento no banco antes da mudança: 0 sobreposições (só existem as safras 2 e 4, sem talhão em comum, contando inclusive as finalizadas). Sem migração.
- 2026-11-02 — Onda C do Romaneio: receitas no Resumo Financeiro. JSON `?resumo=` ganhou (só campos novos): `temRomaneio`, `receitaBruta`, `despesasVenda`, `receitaLiquida`, `recebido`, `aReceber`, `qtdRomaneios`, `caixasVendidas`, `resultado` (receita líquida − custo total), `margemPct` (resultado ÷ receita líquida, 0 sem receita) e `receitaLiquidaSemTalhao`. Cada item do `rateio` também ganhou os campos de receita e `resultadoTalhao` (receita líquida − custo lançado no Diário). Tela: seção "Receitas (Romaneios)" com 4 cards, margem verde/vermelha, linha "a receber" e "Sem vendas registradas" quando não há venda; colunas Receita líquida e Resultado no rateio, com "—" nos talhões sem venda e totais do filtro. Proteção: `to_regclass` antes de ler `romaneio`. Corrigido também: os títulos dos cards da página ficavam invisíveis (CSS global com texto branco sobre `bg-white`); agora usam `text-dark`, só nesta tela.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
- 2026-12-10 — Correções do teste E2E de 09/12: (bug 19) `SafraDAO.inserirTalhao` recusa talhão inexistente ou de outra Área de Produção (AreaInvalidaException → 400); (bug 25) `?resumo=` com id ausente/não numérico → 400, `?id=`/`?resolver=`/`data` inválidos → 400, e `resumoSafra.jsp` só chama o servidor com id numérico (mensagem na tela sem id); XSS: lista, selects e talhões da safra escapados com `rsEsc`.
