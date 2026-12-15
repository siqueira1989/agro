# Relatório final de implementação — medidas de segurança (15/12/2026)

Escopo: auditoria de back-end/AJAX, PostgreSQL e criptografia, front-end, autenticação e sessão, mais o pedido de **limite de acesso por inatividade**.
Ambiente: Tomcat local + banco de dev. Testes pela API (curl) e no Chrome (login `admin`).
Base: correções do teste E2E de 09–10/12/2026 (`docs/RELATORIO_CORRECOES_E2E_2026-12-10.md`).

## 1. Diagnóstico por criticidade e o que foi feito

### Alto

| # | Achado | Onde | Risco | Correção aplicada | Teste |
|---|---|---|---|---|---|
| A1 | **Sem proteção CSRF**: qualquer site aberto no navegador do admin podia disparar POST/DELETE nas rotas | `Filter/AuthFilter.java` (nenhuma checagem de token) | Ações forjadas com a sessão da vítima (apagar, pagar, cadastrar) | Token por sessão (`Util/CsrfUtil`) publicado no cookie `XSRF-TOKEN`; `main.js` (`$.ajaxPrefilter`) envia `X-CSRF-Token` em todo POST/PUT/PATCH/DELETE; o `AuthFilter` confere o token e também `Origin`/`Referer` | Sem token → 403; token errado → 403; Origin de outro host → 403; token certo → 200. Telas (Ativar/Desativar parceiro) funcionando no Chrome |
| A2 | **Login sem proteção contra força bruta** | `Controller/LoginServlet.java` | Teste de senhas em série | `Util/LoginThrottle`: 5 falhas por usuário (20 por IP) em 15 min → bloqueio de 15 min com HTTP 429 e `Retry-After`, mesmo com a senha certa durante o bloqueio | 5 erros seguidos → 6ª tentativa 429; senha certa do usuário bloqueado → 429 |
| A3 | **Aplicação conectava ao banco como superusuário `postgres`** | `agro.properties` (`db.user`) | Uma falha de SQL ou RCE vira controle total do servidor de banco | Usuário `agro_app` (sem superuser/CREATEDB/CREATEROLE, só SELECT/INSERT/UPDATE/DELETE e USAGE em sequências). Migrações (DDL) usam `db.migration.user` (`PostgresConnection.getMigrationConnection`). Script em `docs/seguranca/db_menor_privilegio.sql` | Tomcat sobe e opera como `agro_app`: GETs, create/delete de despesa, gerar folha (67), PDF de romaneio — sem `permission denied` no log |
| A4 | **XSS refletido nas mensagens de alerta**: `.html(msg)` com texto do servidor, que inclui valores digitados (ex.: `Tipo de vale inválido: "..."`) | `main.js`: `mostrarAlerta`, `exibirAlertaLogin`, `cpAlerta`, `ebAlerta`, `rmAlerta` | Script injetado no painel do admin | `sanitizarMsg()`: escapa tudo e só devolve `strong, b, em, code, ul, li, br` sem atributos; aplicado nas 5 funções | `<img onerror>` e `<script>` viram texto |

### Médio

| # | Achado | Correção | Teste |
|---|---|---|---|
| M1 | **Sem limite de acesso por inatividade** (a sessão só expirava no servidor, 30 min, sem aviso) | **Cliente**: 15 min sem mouse/teclado/rolagem/toque encerra a sessão; 1 min antes aparece o aviso "Sessão prestes a expirar" com contagem e botões *Continuar conectado* / *Sair agora*; o último instante de atividade fica no `localStorage` (vale entre abas). **Servidor**: ociosidade 20 min (`web.xml`), batimento a cada 4 min enquanto há atividade (`SessaoServlet`) e **vida máxima absoluta de 10 h** da sessão (`AuthFilter`) | Chrome: simulado 14 min 20 s → aviso com contagem; *Continuar* fecha o aviso; simulado 15 min → logout e login com "Sua sessão foi encerrada por inatividade." |
| M2 | **Enumeração de contas**: mensagens diferentes para "usuário inativo" e "sem acesso ao sistema" | `LoginServlet`: mensagem única "Usuário ou senha inválidos."; o motivo real vai só para o log; inativo/sem nível também contam como falha | Parceiro e usuário inexistente → mesma resposta (401) |
| M3 | **Sem Content-Security-Policy** | `SecurityHeadersFilter`: CSP com `default-src 'self'`, CDNs usados (jquery, jsdelivr, cdnjs, datatables, fonts), `connect-src 'self'`, `object-src 'none'`, `base-uri 'self'`, `form-action 'self'`, `frame-ancestors 'self'`; mais `Cross-Origin-Opener-Policy`. **Limite**: mantém `'unsafe-inline'` em scripts porque as telas usam `onclick` inline | Nenhuma violação de CSP no console em 4 telas; layout intacto |
| M4 | **Páginas 400/403/404/405 do Tomcat** mostram a versão do servidor | `web.xml` aponta essas páginas para `erro.jsp` (genérica; JSON para AJAX) | — |
| M5 | **Corpo de requisição sem limite** | `AuthFilter`: corpo > 5 MB → 413; `LoginServlet`: lê no máximo 4 KB | — |
| M6 | **Sem limite geral de requisições** (raspagem/abuso) | `AuthFilter`: 1.500 requisições/min por sessão → 429 | — |
| M7 | JSON malformado no login gerava NullPointerException (500) | `LoginServlet` responde 400 "Requisição inválida." | `{x` → 400 |

### Já adequado (verificado, sem alteração)

- **SQL Injection:** consultas com `PreparedStatement`; as concatenações restantes usam listas fechadas (`DiarioCampoDAO`, `FuncionarioDAO`) ou nomes de tabela validados (`MigracaoCriptografia.nome()`).
- **Hash de senha:** PBKDF2-HMAC-SHA256, 210.000 iterações, sal por senha (`Util/SenhaUtil`); mensagem de login em tempo constante para usuário inexistente.
- **Criptografia de campos:** AES-256-GCM, IV de 12 bytes aleatório por gravação (`SecureRandom`), chaves fora do código (`agro.properties` não versionado ou `AGRO_ENC_KEYS`/`AGRO_SECRETS_FILE`), índice cego HMAC para busca.
- **Sessão:** novo id após o login (anti-fixação), `HttpOnly`, `SameSite=Lax`, `Secure` automático em HTTPS, rastreio só por cookie, `Cache-Control: no-store` nas páginas autenticadas, logout invalida a sessão.
- **Upload de arquivos:** o sistema não tem upload (nenhum `multipart`/`input type=file`): não se aplica.
- **IDOR/RBAC:** o sistema é de um único perfil (ADMIN, aplicado desde 10/12/2026 no `AuthFilter`); não há recurso "do usuário" a proteger. Perfis novos exigem mapa rota → nível.
- **Vazamento em logs:** `Util/LogUtil` grava a pilha só no log e devolve um código ao usuário; `Security/Redactor`/`SafeLog` mascaram dados sensíveis. Nenhum log de senha encontrado.
- **Dados no front-end:** `localStorage` guarda só o horário da última atividade; nenhum token ou dado pessoal.

## 2. Arquivos alterados

`Filter/AuthFilter.java`, `Filter/SecurityHeadersFilter.java`, `Controller/LoginServlet.java`, `Controller/LogoutServlet.java`, `Util/PostgresConnection.java`, `Util/SchemaMigrator.java`, `WEB-INF/web.xml`, `erro.jsp`, `login.jsp`, `JS/main.js`.
Novos: `Util/CsrfUtil.java`, `Util/LoginThrottle.java`, `Controller/SessaoServlet.java`, `docs/seguranca/db_menor_privilegio.sql`.

## 3. Configuração

| Chave (`agro.properties`) | Padrão | Função |
|---|---|---|
| `seguranca.login.maxFalhas` | 5 | falhas por usuário antes do bloqueio |
| `seguranca.login.janelaMin` | 15 | janela de contagem |
| `seguranca.login.bloqueioMin` | 15 | duração do bloqueio |
| `db.user` / `db.password` | — | usuário de runtime (dev: `agro_app`) |
| `db.migration.user` / `db.migration.password` | vazio = usa o pool | dono do esquema, só para migrações |

Constantes no código: inatividade no cliente 15 min (`main.js`), ociosidade do servidor 20 min (`web.xml`), vida máxima 10 h e 1.500 req/min (`AuthFilter`).

## 4. O que muda para quem testa ou integra

- **Todo POST/PUT/PATCH/DELETE autenticado exige o cabeçalho `X-CSRF-Token`** (valor do cookie `XSRF-TOKEN`). Scripts curl e o teste E2E precisam enviá-lo; o navegador já envia.
- O usuário de runtime do banco não executa DDL: tabela nova só por migração (`db.migration.*`); os `DEFAULT PRIVILEGES` já concedem DML nas tabelas novas do dono.
- Em dev, o `agro.properties` anterior (com `postgres`) tem cópia em `C:\Users\lucia\agro-backup-chaves\agro.properties.antes-agro_app.bak`.

## 5. Pendências e recomendações (não aplicadas)

1. **Trocar a senha do `admin`** (hoje `123456`, só aceitável em dev) e criar **política de senha** (tamanho mínimo, complexidade) nos cadastros que gravam `usuario/senha`.
2. **Produção:** HTTPS obrigatório (`SecurityHeadersFilter` com `requireHttps`, HSTS já emitido em HTTPS), `AGRO_ENC_KEYS` fora do WAR e `AGRO_ENC_REQUIRED=true`, criar o `agro_app` com `db_menor_privilegio.sql` e senha forte.
3. **SSL no PostgreSQL:** adicionar `?sslmode=verify-full` na `db.url` quando o banco não estiver na mesma máquina.
4. **CSP estrita:** remover `'unsafe-inline'` exige tirar os `onclick`/`<script>` inline das telas (refatoração grande) e usar nonce.
5. **PBKDF2:** OWASP recomenda hoje 600.000 iterações (ou Argon2id/bcrypt). Subir `seguranca.pbkdf2.iteracoes`; o hash se atualiza conforme o uso.
6. **Logout por GET** (`LogoutServlet`) permite "logout forçado" por link; mudar para POST com token.
7. **Bloqueio de login em memória:** com mais de uma instância do Tomcat, mover o contador para o banco/cache compartilhado.
8. **Mascarar CPF** na lista de funcionários (hoje completo, para o admin).
9. **Auditoria de acesso** (log de logins, falhas e ações sensíveis em tabela própria).
10. Lacunas de segurança do E2E ainda abertas: ver "Pendente" em `RELATORIO_CORRECOES_E2E_2026-12-10.md`.
