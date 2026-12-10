# Módulo Ponto Eletrônico

**Objetivo:** marcações de ponto, espelho mensal, faltas, vales e fechamento do ponto por funcionário.
**Menu:** RH → Ponto Eletrônico

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerPontoEletronico.java` — `@WebServlet("/ControllerPontoEletronico")` (único servlet por anotação; os outros estão no `web.xml`) |
| DAO | `Model/Dao/PontoEletronicoDAO.java` |
| Model | `PontoEletronico.java` |
| Service | `Service/FolhaCalculoService.java`, `Service/CalculoPontoRural.java` (compartilhados) |
| View | `view/admin/pontoeletronico.jsp` |
| JS | `main.js` → bloco `/* ========== pontoeletronico.jsp ========== */` |

**Ações:** `pontos`, `registrar_ponto`, `salvar_ponto_manual`, `editar_ponto`, `excluir_ponto`, `faltas`, `registrar_falta`, `excluir_falta`, `vales`, `registrar_vale`, `excluir_vale`, `fechamento`, `fechar_folha`.

## Banco
- `ponto_eletronico`; também escreve em `falta_funcionario`, `vale_funcionario`, `fechamento_folha_ponto`.
- V40: `ponto_eletronico.trabalho_em_folga` + `motivo_folga` (EXTRA|PRODUCAO); lê `escala_clt`, `escala_clt_dia`, `parametro_jornada` (módulo CLT).

## Dependências
- **CLT** usa as mesmas tabelas e DAOs (`FaltaFuncionarioDAO`, `ValeFuncionarioDAO`, `FechamentoFolhaDAO`) — coordenar.
- **Diarista** grava presença em `ponto_eletronico`.
- **Folha de Pagamento** lê o ponto (`PontoEletronicoDAO`).

## Gancho da escala 5x2 (V40, autorizado só para isso)
`salvar_ponto_manual`, `editar_ponto` e `registrar_ponto` chamam `Service/PontoValidacaoService` antes de gravar. **V41:** CLT **sem** escala também recebe os alertas de teto semanal, intrajornada e interjornada (409 com confirmação, nunca bloqueio; chave `validacao_sem_escala=NAO` desliga); dia de folga, 6º dia e motivo seguem só para quem tem escala. Detalhe do gancho: dia de folga sem `motivo_folga` → HTTP 400 `{requerMotivo:true}`; alertas (6º dia consecutivo, teto semanal vigente 44/42/40, intrajornada < 1 h para jornada > 6 h, interjornada < 11 h — **os dois últimos são novos**) → HTTP 409 `{requerConfirmacao:true, avisos:[{codigo,msg}]}`; reenviar o mesmo JSON com `confirmar:true` (e `motivo_folga`). Depois de gravar, `PontoEletronicoDAO.definirTrabalhoEmFolga` marca o dia (EXTRA: `extra_minutos = total_minutos`). Novo: `PontoEletronicoDAO.listarEntre`. Telas: modal do perfil CLT (bloco de motivo + "Confirmar e salvar") e `pontoPost` do `pontoeletronico.jsp` (prompt do motivo e confirm).

## Pendências
- [ ] Validar com o contador: EXTRA em dia de folga vira `extra_minutos = total` (1,5×); em domingo a folha aplica 100% (ver Pendências do módulo CLT).

## Histórico
- 2026-12-10 — **Teste E2E 09/12/2026:** bug 6 — `registrar_ponto`, `salvar_ponto_manual` e `editar_ponto` recusam (400) dia com falta, e `registrar_falta` recusa dia com ponto. Bug 22 — jornada > 16 h e demais erros de sequência viram 400 com a mensagem (antes `IllegalArgumentException` → 500). Bug 26 — saída antes da entrada exige `noturno:true`; sem ele, 400 `{requerNoturno:true}`, e as telas (modal do perfil CLT e `pontoPost` do `pontoeletronico.jsp`) pedem confirmação e reenviam. Bug 9 — `registrar_vale` valida `tipovale`, valor > 0 e existência da pessoa; `excluir_vale` não apaga DESCONTADO. Bug 25 — GET com período inválido → 400. P2 — `somarMinutosExtras` por intervalo de datas. Não testado no navegador.

- 2026-12-06 — Gancho de escala 5x2/jornada (V40) no lançamento de ponto do CLT; ver seção acima e `clt.md`.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
