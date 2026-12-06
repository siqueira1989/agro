# Módulo Perfil CLT

**Objetivo:** perfil do funcionário CLT rural: salário, faltas, vales, ponto, fechamento mensal, desligamento e readmissão.
**Menu:** RH → Perfis e Fechamento (CLT) · RH → Escalas CLT

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerCLT.java` — URL `/ControllerCLT`; `Controller/ControllerEscalaCLT.java` — URL `/ControllerEscalaCLT` (V40, mapeado no `web.xml`) |
| DAO | `Model/Dao/FuncionarioCLTDAO.java`, `Model/Dao/FaltaFuncionarioDAO.java`, `Model/Dao/FechamentoFolhaDAO.java`, `Model/Dao/ValeFuncionarioDAO.java` |
| Model | `FuncionarioCLT.java`, `FaltaFuncionario.java`, `FechamentoFolha.java`, `ValeFuncionario.java`, `TipoAtividadeRural.java` |
| Service | `Service/FolhaCalculoRuralService.java`, `Service/CalculoPontoRural.java` (compartilhados — ver Dependências); V40: `EscalaRegras` (5x2, gerador de revezamento), `JornadaVigente`, `PontoRegras` (alertas do ponto), `PontoValidacaoService` (gancho do ponto); `ParametrosFolhaService` **só o divisor da hora** |
| View | `view/admin/perfilCLT.jsp`, `view/admin/escalaCLT.jsp` (V40) |
| JS | `main.js` → `initPerfilCLT()` / `carregarPerfilCLT()` e o bloco até `helpers de formatação usados no módulo CLT` |

**Ações do `ControllerEscalaCLT` (V40):** GET `parametros`, `resumo`, `colaboradores`, `turmas`, `grade`, `alertas`; POST `criarFixa`, `gerarRevezamento`, `salvarDias`, `incluirVigencia`.

**Ações:** `perfil`, `calcularfechamento`, `atualizarsalario`, `atualizarstatus`, `registrarfalta`, `excluirfalta`, `registrarvale`, `excluirvale`, `marcarvaledescontado`, `desligarvinculo`, `readmitir`.

## Banco
- `funcionarioclt`, `falta_funcionario`, `fechamento_folha_ponto`, `vale_funcionario`; lê `ponto_eletronico`, `vinculo_empregaticio`.
- Migrações: V3 (CLT rural), V8 (multimodo), V21 (regras de custo/folha), V22 (encargos), **V40 (escala 5x2, jornada por vigência, trabalho em folga)**.
- V40: `parametro_jornada` (vigência, horas/semana, divisor mensal, máx. dias seguidos = 5, folga dominical a cada N semanas), `escala_clt` (cabeçalho FIXA|ROTATIVA por colaborador, `folga1/folga2` ISO 1=seg…7=dom), `escala_clt_dia` (TRABALHO|FOLGA dia a dia, origem GERADA|MANUAL) e, em `ponto_eletronico`, `trabalho_em_folga` + `motivo_folga` (EXTRA|PRODUCAO).

## Dependências
- **Ponto Eletrônico**: mesmas tabelas de ponto, falta, vale e fechamento — coordenar.
- **Pagamento**: o modal de pagamentos é incluído no perfil.
- `FolhaCalculoRuralService` também é usado por **Diário de Campo** (custo da hora) e `VinculoDAO`.
- **Funcionário** (cadastro base e `VinculoDAO`).
- **Folha / Diário — divisor da hora (V40).** `ParametrosFolhaService.valorHoraFolha(salário, jornada, dataRef)` passou a usar o divisor da vigência de `parametro_jornada` na data de referência (220 → 210 em 15/12/2026 → 200 em 15/12/2027). A data é a do **período** (último dia do mês no `FolhaCalculoRuralService`/`FolhaCalculoService`), nunca a data de hoje: períodos até nov/2026 seguem em 220 mesmo se recalculados depois, e o `fechamento_folha_ponto` gravado não é recalculado. O 2-argumentos antigo continua devolvendo 220. **Sem vigência cadastrada ou banco indisponível: 220.**
- **Diário de Campo — NÃO é afetado pelo divisor.** Investigado: o custo da hora do Diário usa `custoHoraProdutiva`/`custoHoraExtraCLT` (salário ÷ jornada × dias úteis do mês), que **não** usa o divisor 220; só `valorHoraFolha` usa. A premissa de que o custo da hora no Diário passaria a seguir 210/200 não se confirmou — o Diário só será afetado se o Gerente decidir também trocar o custeio. A tela do perfil CLT (`ControllerCLT#valorHoraExtraEfetivo`) também usa dias úteis, não o divisor: continua divergente da folha (já era).

## Regras da escala 5x2 (EC 141/2026) — V40
**ATENÇÃO — a validar pelo jurídico/contador:** as datas (15/12/2026 → 42 h/210; 15/12/2027 → 40 h/200), os divisores e a periodicidade da folga dominical foram informados pelo usuário; as fontes divergem em 1 dia (15 ou 16/12), o texto do Decreto 13.173/2026 não foi lido e **não foi verificada regra específica para trabalhador rural**. Tudo é parâmetro (`parametro_jornada`, tela Escalas CLT → Jornada por vigência); a tela só afirma o que está nesses parâmetros.

1. **5x2 obrigatório** (semana seg–dom): FIXA exige a escolha explícita dos 2 dias de folga (qualquer par); 6x1 / 1 folga / padrão diferente de 5x2 → **HTTP 400** com mensagem (servidor) e bloqueio na tela. Dados antigos seguem legíveis; nada novo em 6x1.
2. **FIXA** = mesmo par toda semana (sem linhas por dia; o dia é derivado). Alerta se nenhuma folga é o domingo. **ROTATIVA** = gerador por turma (`EscalaRegras.gerarRevezamento`, busca com retrocesso): 2 folgas/semana, ≤ 5 dias seguidos (inclusive na virada de semana e a partir da corrida anterior já gravada), os 7 dias com ≥ N pessoas (padrão 1), folga dominical conforme o parâmetro; período ampliado a semanas completas; grava `escala_clt_dia` e substitui o que existir nas datas. Ajuste manual: `salvarDias` revalida (≥ 2 folgas por semana completa e ≤ 5 seguidos) — trocar sempre duas folgas de uma vez.
3. **Domingo:** `domingo_folga_a_cada_semanas` (**padrão provisório 3, a validar**): ao menos 1 domingo de folga a cada N domingos; a aba Alertas aponta quem trabalha ≥ N domingos seguidos nas próximas 12 semanas.
4. **Ponto (gancho no Ponto Eletrônico):** só para CLT **com** escala. Dia de FOLGA exige `motivo_folga` EXTRA ou PRODUCAO (400 sem motivo); EXTRA grava `extra_minutos = total_minutos` (a folha paga pelas regras de hora extra que já existem); PRODUCAO não gera extra (pagamento por caixa no Diário/Produção). Alertas que exigem confirmação (HTTP 409 → reenviar com `confirmar:true`): 6º dia consecutivo, semana acima do teto vigente (44/42/40), intrajornada < 1 h para jornada > 6 h, interjornada < 11 h. **Intra e interjornada são validações NOVAS (não existiam antes).**
5. **CLT sem escala (decisão do usuário):** selo SEM ESCALA no perfil e na lista; nenhum bloqueio nem validação (inclusive teto semanal e intra/interjornada ficam sem aplicação para eles). Não há escala automática.
6. **Diário:** a presença pelo ponto não mudou — um CLT que trabalhou na folga tem linha em `ponto_eletronico` com `folga_compensatoria=false` e continua aparecendo; a regra de duplicidade (mesma pessoa uma vez por dia) não foi tocada.

## Pendências
- [ ] **"Domingo 100%" × escala 5x2 (NÃO alterado — levar ao usuário e ao contador).** `FolhaCalculoRuralService` paga **100% (2×)** todas as horas de domingo trabalhado se a semana não tiver um ponto com `folga_compensatoria=true`; a escala nova não marca esse campo. Exemplo (salário R$ 2.200,00, jornada 8 h, divisor 210): hora = 2.200/210 = R$ 10,4762; um domingo de 8 h em escala rotativa em que o domingo é dia normal (folgas na qua+qui) paga extra de 8 × 10,4762 × 2 = **R$ 167,62** além do salário (R$ 160,00 com divisor 220); com 4 domingos no mês = **R$ 670,48 (≈ 30% do salário)**, sem que haja hora extra nem trabalho na folga. Em FIXA sáb+dom, o domingo trabalhado com motivo EXTRA cai nessa mesma regra (100%) enquanto o sábado em EXTRA paga 50% (`extra_minutos`). Decidir: domingo normal na escala não é 100%; o que fazer com domingo em dia de folga.
- [ ] Jurídico/contador: confirmar datas (15 ou 16/12), divisores, teto semanal para o trabalhador rural, periodicidade da folga dominical (padrão provisório 3) e a data de referência do divisor em **mês misto** (dez/2026 e dez/2027): hoje vale a vigência do **último dia do período** (dez/2026 inteiro em 210). Divisor por dia (pro rata) não foi implementado.
- [ ] Decidir se SEM ESCALA também deve receber as validações de teto semanal e intra/interjornada (hoje não recebem, por decisão do usuário).
- [ ] `ControllerCLT#valorHoraExtraEfetivo` (tela do perfil) não segue o divisor da vigência (usa dias úteis); divergência anterior ao V40.
- [ ] Cálculo do teto semanal compara o total do ponto (inclui horas extras); não há compensação/banco de horas.

## Histórico
- 2026-12-06 — **EC 141/2026 (pedido do Gerente Geral, V40):** escalas 5x2 (FIXA/ROTATIVA), jornada por vigência (44/42/40), divisor da hora por data, trabalho em folga (EXTRA/PRODUCAO) e alertas no ponto. Tela nova Escalas CLT (RH). 15 testes JUnit 5 (`src/test/java/Service/CltEscalaTest.java`, `mvnw.cmd test`; JUnit 5 e surefire adicionados ao `pom.xml`). Ver "Regras da escala 5x2" e Pendências.
- 2026-11-02 — Correção (teste geral do Gerente): `renderHeaderCLT` (main.js) usava a variável inexistente `vinculoAtivo` na última linha; o `ReferenceError` interrompia o carregamento do perfil (cards, ponto, faltas, vales, fechamento e pagamentos não renderizavam). Trocado por `temAtivo` (vínculo sem desligamento).
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
