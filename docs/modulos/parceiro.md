# Módulo Parceiro

**Objetivo:** cadastro de parceiros (fornecedores, clientes) com endereço via ViaCEP.
**Menu:** Configuração → Parceiro

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerParceiro.java` — URL `/ControllerParceiro` |
| DAO | `Model/Dao/ParceiroDAO.java` |
| Model | `Parceiro.java`, `TipoParceiro.java` (bases `Pessoa`, `PessoaCnpj`, `PessoaFisica` são compartilhadas — ver núcleo) |
| View | `parceiro.jsp`, `CadastroParceiro.jsp` |
| JS | `main.js` → seção `MÓDULO PARCEIRO` + blocos `parceiro.jsp`, `CadastroParceiro.jsp` (ViaCEP) |

**Ações:** `create`, `dados`, `update`, `delete`.

## Banco
- `parceiro` (tipo de parceiro: V10).

## Dependências
- **Insumo**: fornecedor do insumo (`InsumoDAO` faz join com `parceiro`; `ControllerInsumo` usa `ParceiroDAO`).
- **Estoque**: movimento de entrada guarda o parceiro (`EstoqueMovimentoDAO`, `ControllerEstoque`).

- **Romaneio** (bloco "Dados do destino") lê de `parceiro` as colunas **`logradouro varchar(120)`, `bairro varchar(60)`, `cidade varchar(60)`, `uf char(2)`** (V36, opcionais/nulas) e o JSON de `GET /ControllerParceiro?id=` traz as mesmas chaves (`logradouro`, `bairro`, `cidade`, `uf`). Não renomear/remover sem avisar o Romaneio.

## Pendências
- [x] Testado em 2026-11-04 (cadastro e edição com CEP gravam logradouro, bairro, cidade, UF).
- [ ] Número "S/N" é gravado como 0 (coluna inteira em `pessoa`); a edição mostra 0. Se quiserem exibir "S/N", tratar 0 na tela ou mudar a coluna para texto (migração; avisar Funcionário, que usa a mesma base `Pessoa`).

## Histórico
- 2026-12-10 (E2E 09/12, bugs 2/4/13/23): lista com `render.text()` (XSS); botão Ativar/Desativar usava `/ControllerParceiro` sem `AGRO_CTX` (404). `ControllerParceiro`: create/update validam nome obrigatório, CNPJ obrigatório com dígitos verificadores (numérico e alfanumérico RFB 2026), e-mail (se informado); update recusa CNPJ de outro parceiro (`ParceiroDAO.existeCNPJEmOutroParceiro`), devolve 404 se o id não existe e mantém a situação se ela não vier; número "S/N"/vazio grava 0, outro texto → 400; JSON malformado → 400. Sessão de correções do Gerente.
- 2026-12-02: removida a página órfã `AtualizarParceiro.jsp` (HTTP 500) e o bloco dela no `main.js` (`pesquisacep`, `meu_callback`, `limpa_formulario_cep_atualizarParceiro`, máscaras); a edição segue pelo modal de `parceiro.jsp`. Autorizado pelo usuário.
- 2026-11-04: endereço completo gravado (V36: logradouro, bairro, cidade, uf); campos do ViaCEP agora editáveis em `parceiro.jsp` e `CadastroParceiro.jsp`; create/update/GET incluem os campos. Edição só chama o ViaCEP se o cadastro não tem endereço gravado. Pedido do Gerente para o Romaneio. Corrigido junto: `carregarDadosParceiro` e o redirecionamento pós-cadastro não usavam `AGRO_CTX` (404 sob /agro).
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
