# Proteção de dados sensíveis (LGPD) — Agro Tech One

Escopo: **CNPJ** e documentos associados (IE, CPF/CNPJ do produtor, CPF/CNH do motorista),
**endereços** (pessoas, parceiros, propriedades) e **informações financeiras** (pagamentos,
dados bancários, salários, custos, preços).

Este pacote foi feito **sobre `fix/auditoria-2026-08`**, que já havia resolvido: `AuthFilter`
em `/*`, credenciais do banco fora do código (`agro.properties`), senhas com PBKDF2
(`SenhaUtil` + `MigracaoSenhas`), senha nunca devolvida ao navegador, `LogUtil` com código
`AGRO-XXXXXX` no lugar de `printStackTrace`/`e.getMessage()` de banco, e DAOs que não engolem
`SQLException`. Aqui entram: criptografia em repouso, índice cego, selo de integridade,
redação de logs, minimização de respostas e endurecimento de transporte/sessão.

## 1. Mapeamento (o que é sensível e onde estava exposto)

| Dado | Banco | API / tela | Risco antes |
|---|---|---|---|
| CNPJ, IE do parceiro | `pessoacnpj` → `parceiro` | `ControllerParceiro` (listagem completa), `?cnpj=` na URL, romaneio impresso | texto puro; listagem devolvia tudo; CNPJ em access log |
| CEP, complemento | `pessoa` (funcionários, parceiros), `areaproducao` | cadastros, romaneio | texto puro |
| Logradouro, bairro | `parceiro`, `areaproducao` | cadastros, romaneio | texto puro |
| CPF/CNPJ e IE do produtor | `areaproducao` | área de produção, romaneio | texto puro |
| Doc. da transportadora, CPF/CNH do motorista | `romaneio` | romaneio | texto puro |
| Banco / nº do cheque | `romaneio_pagamento` | pagamentos do romaneio | texto puro |
| Banco, agência, conta, chave PIX | `pagamento` | perfil CLT/diarista | texto puro; HTML sem escape (XSS) |
| Valores (pagamentos, salários, custos, preços) | `NUMERIC` em várias tabelas | relatórios, folha, safra | alteração direta no banco passava despercebida |
| Tudo acima nos logs | `java.util.logging` / `System.out` | — | PostgreSQL ecoa valores (`Key (cnpj…)=(…)`, `Failing row contains (…)`) |

## 2. O que foi implementado

### Criptografia em repouso — `Security.FieldCrypto` (AES-256-GCM, JCA do JDK)
* Nenhum algoritmo próprio: `Cipher AES/GCM/NoPadding`, IV de 12 bytes do `SecureRandom`,
  tag de 128 bits. Formato `enc:<idChave>:<base64url(IV ‖ cifrado ‖ tag)>`.
* **AAD = contexto da coluna** (`pessoacnpj.cnpj`, `pagamento.conta`…): copiar um valor cifrado
  para outra coluna, truncar ou alterar um byte → `DataIntegrityException`. Na tela aparece
  `[dado inválido]` e o evento vai ao log (sem o valor).
* **Rotação**: `agro.enc.keys=v1:…,v2:…` + `agro.enc.active.key=v2`; a leitura usa o id
  gravado em cada valor; o boot recifra o que estiver com chave antiga.
* **Legado**: valores sem `enc:` são lidos como estão; o boot os cifra (ver §3).
* Chave ausente com dado cifrado → `CryptoUnavailableException` (fail-closed: não exibe nem
  regrava lixo por cima do dado).

| Coluna | Proteção |
|---|---|
| `pessoacnpj.cnpjpessoacnpj` | AES-GCM + índice cego `cnpj_bidx` (HMAC-SHA256, chave própria) para busca/duplicidade; aceita CNPJ alfanumérico |
| `pessoacnpj.inscricaoestadualpessoacnpj` | AES-GCM |
| `pessoa.cep`, `pessoa.complemento` | AES-GCM |
| `parceiro.logradouro`, `parceiro.bairro` | AES-GCM |
| `areaproducao.cep/complemento/logradouro/bairro/cpf_cnpj_produtor/inscricao_estadual` | AES-GCM |
| `romaneio.transportadora_doc/motorista_cpf/motorista_cnh` | AES-GCM |
| `romaneio_pagamento.banco/numero_cheque` | AES-GCM |
| `pagamento.banco/agencia/conta/chave_pix` | AES-GCM; listagem devolve conta/PIX mascarados |
| `pagamento` (registro inteiro) | **Selo de integridade** `selo_integridade` (AES-GMAC) sobre favorecido, período, valor, forma, dados bancários, data e observação; a tela mostra “registro alterado” se não conferir |

Cidade/município e UF ficam em claro (baixa identificabilidade, usados em relatórios).

**Por que os valores monetários não foram cifrados:** `valor`, `salariomensal`, custos e preços são
somados/filtrados no SQL (safra, folha, relatórios). Cifrá-los quebraria essas consultas. Eles são
protegidos por: autenticação obrigatória, selo de integridade no livro de pagamentos, redação em
logs/erros e TLS. Se for necessário cifrá-los no futuro, o caminho é mover as agregações para a
aplicação ou usar criptografia de disco/tablespace no PostgreSQL.

### Vazamento em logs, erros e respostas
* `Security.Redactor`: mascara CNPJ (inclusive alfanumérico), CPF, CEP, `R$ …`, pares
  `chave=valor` sensíveis (cnpj, cep, conta, pix, senha, salario, valor, custo…) e os valores
  ecoados pelo PostgreSQL (`Key (…)=(…)`, `Failing row contains`, `A linha que falhou contém`).
* `Util.LogUtil` passa **toda** mensagem e exceção pelo `Redactor` antes do `java.util.logging`
  (`Redactor.sanitize(Throwable)` copia a exceção com mensagens redigidas, preservando classe,
  pilha, causas e `SQLException.getNextException`).
* `Security.SecurityBootstrap` instala `RedactingOutputStream` sobre `System.out/err` (cobre os
  `println` que ainda restam).
* `Security.SafeLog.mensagemCliente(e)`: erro de banco/cripto → mensagem padrão com código
  `AGRO-XXXXXX`; mensagem de negócio passa redigida. Os controllers desta branch já devolvem
  ao cliente só mensagens de exceções de negócio (P1-15); essas foram mantidas, porque
  mostram ao próprio usuário valores que ele digitou.

### Acesso e over-fetching
* Listagem de parceiros (`GET /ControllerParceiro`): só os campos da tabela, CNPJ mascarado
  (`12.***.***/****-90`); endereço completo e IE só no `GET ?id=` da edição.
* Verificação de CNPJ por `POST {acao:"verificarcnpj"}` — CNPJ fora da URL/access log.
* `LoginServlet`: `changeSessionId()` após autenticar (fixação de sessão).
* `web.xml`: cookie de sessão `HttpOnly`, `SameSite=Lax`, rastreamento só por cookie.
* `main.js`: dados bancários escapados; nome do parceiro escapado no `onclick` (XSS).

### Transporte
* `SecurityHeadersFilter` (declarado no `web.xml`, roda antes do `AuthFilter`):
  `agro.require.https=true` força HTTPS (redireciona GET para `agro.public.host`, recusa o
  resto); `agro.trust.proxy=true` aceita `X-Forwarded-Proto` atrás de proxy; HSTS; `nosniff`;
  `X-Frame-Options`; `Referrer-Policy`; `Cache-Control: no-store` nas respostas dinâmicas.
* Exemplos: `tomcat-server-tls.xml.example` (TLS 1.2/1.3 só AEAD) e `nginx-tls-pqc.conf.example`
  (TLS 1.3 com **X25519MLKEM768** híbrido pós-quântico via OpenSSL ≥ 3.5, fallback X25519).
* PostgreSQL: use `sslmode=verify-full` na URL do banco.

## 3. Implantação

1. **Chaves** (ver `agro-secrets.properties.example`): gere com
   `openssl rand -base64 32` e configure **uma** das opções (ordem de precedência):
   `-Dagro.enc.keys=…` → variável `AGRO_ENC_KEYS` → `agro.properties` (`agro.enc.keys`,
   `agro.enc.active.key`, `agro.blind.index.key`) → arquivo apontado por `AGRO_SECRETS_FILE`.
   **Guarde as chaves em cofre/backup**: sem elas os dados cifrados são irrecuperáveis.
2. **Deploy**: o `SchemaMigrator` aplica a **V42** no boot (só alarga colunas e cria
   `cnpj_bidx`/`selo_integridade`) e, em seguida, `Security.MigracaoCriptografia.executar()`
   cifra os dados legados, calcula o índice cego e sela os pagamentos. Desligável com
   `seguranca.cifrarDadosNoBoot=false`; manual:
   `mvnw -q compile exec:java -Dexec.mainClass=Security.MigracaoCriptografia -Dexec.args=--dry-run`.
3. Ative `agro.enc.required=true` (sobe só com chaves) e `agro.require.https=true` quando o TLS
   estiver no ar.

Sem chaves a aplicação continua funcionando em texto puro e registra um aviso — modo de
transição, não de produção.

**Rotação**: acrescente `v2` em `agro.enc.keys`, mude `agro.enc.active.key=v2` e reinicie; o boot
recifra tudo e re-sela os pagamentos com a chave nova. Remova `v1` só depois disso.
A chave do índice cego **não** é rotacionável sem recalcular `cnpj_bidx` (o boot recalcula).

## 4. Testes

`mvnw -o test` — `Security.*Test`: cifra/decifra, IV único, adulteração (byte, tag, troca de
contexto/coluna, troca de chave), chave ausente, nulos/vazios, legado, rotação, índice cego,
selo (OK/AUSENTE/ADULTERADO), redação de texto, stream, exceções e mensagem ao cliente.
Os DAOs não têm teste de integração com banco (o projeto não tem banco de teste).

## 5. Pendências recomendadas (fora deste pacote)
* CPF de funcionários: aplicar o mesmo padrão (AES-GCM + índice cego) — é usado em buscas e
  checagem de duplicidade, por isso ficou para um pacote próprio.
* Perfis de acesso (RBAC): hoje qualquer usuário logado vê dados financeiros; restringir
  pagamentos/salários a perfis administrativos.
* Selo de integridade para `fechamento_folha_ponto` (o `HashUtil` atual é SHA-256 sem chave e
  pode ser recalculado por quem altera o banco).
* Content-Security-Policy (exige remover scripts inline das JSPs).
