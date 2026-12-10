# Módulo Maquinário

**Objetivo:** cadastro de máquinas e do custo/hora (combustível + manutenção + depreciação).
**Menu:** Configuração → Maquinário

## Escopo
| Camada | Arquivo |
|---|---|
| Controller | `Controller/ControllerMaquina.java` — URL `/ControllerMaquina` |
| DAO | `Model/Dao/MaquinaDAO.java` |
| Model | `Maquina.java` |
| View | `view/admin/maquina.jsp` |
| JS | `main.js` → seção `MÓDULO MAQUINÁRIO` |

**Ações:** `create`, `update`, `delete`.

## Banco
- `maquina` (V15).

## Dependências
- **Diário de Campo**: `diario_maquina` usa o custo/hora; o diário lista máquinas via `/ControllerMaquina`.

## Pendências
- [ ] —

## Histórico
- 2026-12-10 (E2E 09/12, bugs 2/15/23): tabela escapa nome/tipo/marca/identificação (`mqEsc`); custos negativos recusados no `ControllerMaquina` (400), no JS e com `min="0"` no `maquina.jsp`; JSON malformado → 400. Sessão de correções do Gerente.
- 2026-11-02: padronização visual do botão de novo registro (Gerente)
