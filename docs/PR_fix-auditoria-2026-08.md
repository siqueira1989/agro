# fix/auditoria-2026-08 → main

Branch com as correções da auditoria de 29/08/2026 e todos os pacotes de outubro a dezembro de 2026, coordenados pela Gerência Geral do projeto e implementados pelas conversas de cada módulo. São 75 commits e 186 arquivos, com as migrações V28 a V39 aplicadas automaticamente pelo SchemaMigrator.

## O que entra

**Correções da auditoria (agosto/setembro)**
- 28 achados da auditoria e 3 novos, e as correções da revisão adversarial.
- Despesas fixas e variáveis no Diário de Campo; update de despesas que ficava bloqueado.

**Pacote Colheita/Diário (25/10)**
- Preço da caixa por alimento e área, vindo de Despesas (V28).
- Bug "não há safra" ao lançar colheita pela página Colheita.
- Layout da colheita e etapa Processamento (V29, V30).
- Perfil Produção paga as caixas lançadas no Diário, sem duplicar.
- Área de Produção sem exportação Excel/PDF.

**Pacote Romaneio (02/11)**
- Cadastro de embalagens e Processar em grade (V31).
- Despesas de venda com forma de cálculo (V32).
- Módulo Romaneio novo (V33): vendas, despesas, pagamentos em grupo.
- Receitas, resultado e margem no resumo da Safra.

**Teste geral e padronização (02/11)**
- Botões de novo registro padronizados em 20 telas.
- Correção do Perfil CLT, que não carregava os dados.

**Embalagem como insumo (02/11)**
- Embalagem com estoque e preço médio, e página própria em Configuração (V34).
- O custo da embalagem passa a entrar na produção.

**Diário de Campo (04/11)**
- Bloqueio de funcionário duplicado na mesma atividade.
- Presença pelo ponto para CLT e diarista.
- Pergunta "Ir para Colheita e Estoque?" ao concluir uma colheita.
- Tipo travado em Colheita quando o cadastro vem da página Colheita.

**Documento do romaneio (04/11)**
- Dados do produtor (V35) e endereço do comprador (V36).
- Transporte e nota fiscal no romaneio (V37).
- Visualizar e baixar o romaneio em PDF no modelo do usuário.

**Pendências resolvidas (02/12)**
- Estorno de pagamento com histórico (V38).
- Bloqueio de safras sobrepostas no mesmo talhão.
- Remoção da categoria EMBALAGEM obsoleta (V39).
- Remoção da página órfã AtualizarParceiro.jsp.
- Aviso de funcionário repetido no Processar.

## Como foi verificado

- Cada módulo foi testado no navegador pela sua conversa.
- A Gerência fez testes integrados de ponta a ponta, por exemplo colheita → processamento com baixa de estoque → romaneio → pagamentos → resultado da safra.
- Houve um teste geral de 27 páginas.
- Os dados de teste foram apagados ao fim de cada rodada.

Os relatórios técnicos estão em `docs/`:
- `RELATORIO_TECNICO_2026-11-02.docx`
- `RELATORIO_TECNICO_2026-11-04.docx`
- `RELATORIO_REVISAO_ULTIMOS_AJUSTES_2026-12-02.docx`
- `Documentacao_Tecnica_Modulos_2026-10-23.docx`

## Atenção na implantação

- As migrações V28–V39 rodam sozinhas na subida da aplicação. Faça backup do banco antes.
- Após o deploy, conferir: login, Diário de Campo, Colheita (Processar), Romaneio (PDF) e resumo da Safra.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
