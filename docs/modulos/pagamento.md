# Módulo Pagamento

**Objetivo:** registrar, listar e excluir pagamentos feitos aos funcionários; prazo de pagamento CLT.
**Menu:** sem item próprio — modal compartilhado incluído nos 4 perfis (CLT, Diarista, Empreita, Produção).

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerPagamento.java` — URL `/ControllerPagamento` |
| DAO | `Model/Dao/PagamentoDAO.java` |
| Model | — (trabalha com `Map`/JSON) |
| View | `src/main/webapp/pagina/modalPagamento.jsp` (fragmento: precisa de `pageEncoding="UTF-8"`) |
| JS | `main.js` → seção `PAGAMENTOS — compartilhado por todos os perfis` (contrato: cada perfil define `window.__pgCtx = {id, periodo, tipo, valor}` e chama `carregarPagamentos()`) |

**Ações:** `registrar`, `listar`, `excluir`, `prazoclt`.

## Banco
- `pagamento` (V9).

## Dependências
- Incluído por `perfilCLT.jsp`, `perfilDiarista.jsp`, `perfilEmpreita.jsp`, `perfilProducao.jsp` — mudar o contrato `__pgCtx` exige ajuste nos 4 perfis (avisar as conversas deles).

## Pendências
- [ ] Se mudar o cálculo do líquido de um perfil, mudar também `Service/LiquidoPagamentoService` (regra repetida de propósito: o servidor não confia em `__pgCtx.valor`).
- [ ] Sem trava de concorrência: dois pagamentos simultâneos podem passar do teto juntos.

## Histórico
- 2026-12-10 — **Teste E2E 09/12/2026, bug 8:** `registrar` aceita só as formas do modal (PIX, TRANSFERENCIA, DINHEIRO, CHEQUE; outra → 400). Teto = líquido do período − já pago (`PagamentoDAO.somarPago`); o líquido é calculado no servidor por `Service/LiquidoPagamentoService` com a regra de cada perfil (CLT = `salarioLiquido` do fechamento salvo; Diarista, Empreita e Produção = bruto − vales). Acima do teto → **409** `{requerAdiantamento:true, liquido, jaPago, disponivel, msg}`; a tela pergunta e reenvia com `adiantamento:true`, e a observação é gravada com o prefixo `[ADIANTAMENTO acima do saldo de R$ X]`. O tipo do funcionário passa a vir do cadastro (não da tela). Período inválido → 400. Não testado no navegador.
