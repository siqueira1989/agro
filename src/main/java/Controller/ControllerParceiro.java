
package Controller;


import Model.Dao.ParceiroDAO;
import Model.Model.Parceiro;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 *
 * @author lucia
 */
public class ControllerParceiro extends HttpServlet {

  private static final long serialVersionUID = 1L;
  private ParceiroDAO parceiroDao;
   private final Gson gson = new Gson();
  
   public void init() {
        parceiroDao = new ParceiroDAO();
    }
   
       /* ============================================================
       Helper: resposta JSON padronizada
       ============================================================ */
    private void writeJson(HttpServletResponse resp, int status, 
            boolean ok, String msg, String target) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());

        Map<String, Object> payload = new HashMap<>();
        payload.put("ok", ok);
        payload.put("msg", msg);
        if (target != null) {
            payload.put("target", target);
        }

        resp.setStatus(status);
        try (PrintWriter out = resp.getWriter()) {
            out.print(gson.toJson(payload));
            out.flush();
        }
    }
   /* Lê o tipo de parceiro do JSON (aceita "tipo"; cai para "nivel" por compat.). */
   private String lerTipo(JsonObject jsonObject) {
       String tipo = null;
       if (jsonObject.has("tipo") && !jsonObject.get("tipo").isJsonNull()) {
           tipo = jsonObject.get("tipo").getAsString();
       } else if (jsonObject.has("nivel") && !jsonObject.get("nivel").isJsonNull()) {
           tipo = jsonObject.get("nivel").getAsString();
       }
       return Model.Model.TipoParceiro.normalizar(tipo);
   }

   /* Endereço (opcional): logradouro, bairro, cidade, uf. UF sempre 2 letras maiúsculas. */
   private static String texto(JsonObject o, String chave, int max) {
       if (!o.has(chave) || o.get(chave).isJsonNull()) return null;
       String v = o.get(chave).getAsString().trim();
       if (v.isEmpty()) return null;
       return v.length() > max ? v.substring(0, max) : v;
   }

   private void lerEndereco(JsonObject o, Parceiro p) {
       p.setLogradouro(texto(o, "logradouro", 120));
       p.setBairro(texto(o, "bairro", 60));
       p.setCidade(texto(o, "cidade", 60));
       String uf = texto(o, "uf", 2);
       p.setUf(uf == null ? null : uf.toUpperCase());
   }

   @Override
protected void doGet(HttpServletRequest request, HttpServletResponse response)
        throws ServletException, IOException {

    response.setContentType("application/json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());

    String acao = request.getParameter("acao");
    String idParam = request.getParameter("id");

    try (PrintWriter out = response.getWriter()) {

        // 1️⃣ RESUMO (dashboard)
        if ("dados".equalsIgnoreCase(acao)) {
            handleDados(null, response);
            return;
        }

        // 2️⃣ VERIFICAÇÃO DE CNPJ: agora via POST acao=verificarcnpj (LGPD: CNPJ fora da URL/logs de acesso)

        // 3️⃣ BUSCA POR ID (EDIÇÃO)
        if (idParam != null && !idParam.isEmpty()) {
            int id = Integer.parseInt(idParam);
            Parceiro parceiro = parceiroDao.getParceiroById(id);

            if (parceiro != null) {
                out.print(gson.toJson(parceiro));
            } else {
                writeJson(response, HttpServletResponse.SC_NOT_FOUND,
                        false, "Parceiro não encontrado.", null);
            }
            return;
        }

        // 4️⃣ LISTAGEM (opcionalmente filtrada por tipo de negócio)
        String tipo = request.getParameter("tipo");
        List<Parceiro> lista = (tipo != null && !tipo.isBlank())
                ? parceiroDao.listarPorTipo(tipo)
                : parceiroDao.listAllParceiro();
        out.print(gson.toJson(resumoListagem(lista)));   // LGPD: minimização (sem endereço/IE; CNPJ mascarado)

    } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerParceiro.class, "Falha tratada em ControllerParceiro.", e);
        writeJson(response,
                HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                false,
                "Erro ao carregar parceiros",
                null);
    }
}

      /* ============================================================
       POST: create | update | delete com JSON padronizado
       ============================================================ */
    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        request.setCharacterEncoding(StandardCharsets.UTF_8.name());

        StringBuilder json = new StringBuilder();
        try (BufferedReader reader = request.getReader()) {
            String linha;
            while ((linha = reader.readLine()) != null) {
                json.append(linha);
            }
        }

        // E2E bug 23: JSON malformado/sem "acao" devolve 400 {ok:false,msg}, não a pilha do Tomcat.
        JsonObject jsonObject;
        try {
            jsonObject = gson.fromJson(json.toString(), JsonObject.class);
        } catch (com.google.gson.JsonParseException e) {
            jsonObject = null;
        }
        String acao = jsonObject == null ? null : str(jsonObject, "acao");
        if (acao == null) {
            writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, "Requisição inválida (JSON malformado ou sem ação).", "page");
            return;
        }
        switch (acao.toLowerCase()) {
            case "verificarcnpj":
                handleVerificarCnpj(jsonObject, response);
                break;
            case "create":
                handleCreate(jsonObject, response);
                break;
            /* case "dados":
                handleDados(null, response);
                break;*/
            case "update":
               handleUpdate(jsonObject, response);
                break;
            case "delete":
               handleDelete(jsonObject, response);
                break;
            default:
                writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, "Ação inválida.", "page");
        }
    }
   /* LGPD: a listagem só leva o que a tabela exibe; endereço completo e IE
      ficam para a tela de edição (GET ?id=). */
   private List<Map<String, Object>> resumoListagem(List<Parceiro> lista) {
       List<Map<String, Object>> out = new java.util.ArrayList<>(lista.size());
       for (Parceiro p : lista) {
           Map<String, Object> m = new java.util.LinkedHashMap<>();
           m.put("idPessoa", p.getIdPessoa());
           m.put("nomePessoa", p.getNomePessoa());
           m.put("tipoParceiro", p.getTipoParceiro());
           m.put("situacaoPessoa", p.isSituacaoPessoa());
           m.put("telefonePessoa", p.getTelefonePessoa());
           m.put("emailPessoa", p.getEmailPessoa());
           m.put("razaoSocialPessoaCnpj", p.getRazaoSocialPessoaCnpj());
           m.put("cnpjPessoaCnpj", Security.SensitiveData.mascararCnpj(p.getCnpjPessoaCnpj()));
           out.add(m);
       }
       return out;
   }

   private void handleVerificarCnpj(JsonObject jsonObject, HttpServletResponse response) throws IOException {
       String cnpj = jsonObject.has("cnpj") && !jsonObject.get("cnpj").isJsonNull()
               ? jsonObject.get("cnpj").getAsString() : null;
       if (cnpj == null || cnpj.isBlank()) {
           writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, "CNPJ não informado.", null);
           return;
       }
       try {
           Map<String, Object> resultado = new HashMap<>();
           resultado.put("existe", parceiroDao.existeCNPJ(cnpj));
           response.setContentType("application/json");
           response.setCharacterEncoding(StandardCharsets.UTF_8.name());
           try (PrintWriter out = response.getWriter()) { out.print(gson.toJson(resultado)); }
       } catch (Exception e) {
           String cod = Util.LogUtil.erro(ControllerParceiro.class, "Falha ao verificar CNPJ.", e);
           writeJson(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, false,
                   Util.LogUtil.mensagemUsuario("verificar o CNPJ", cod), null);
       }
   }

   /* ----------------------------- CREATE ----------------------------- */
   /* ===================== Validação (E2E 2026-12-09, bug 13) ===================== */

   /** Texto do JSON (null se ausente, JSON null ou não primitivo). Não lança exceção. */
   private static String str(JsonObject o, String chave) {
       if (o == null || !o.has(chave) || o.get(chave).isJsonNull() || !o.get(chave).isJsonPrimitive()) return null;
       return o.get(chave).getAsString();
   }

   /** Texto aparado; ausente vira "" (as colunas antigas são gravadas como string vazia). */
   private static String strOuVazio(JsonObject o, String chave) {
       String v = str(o, chave);
       return v == null ? "" : v.trim();
   }

   private static final java.util.regex.Pattern EMAIL =
           java.util.regex.Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");

   /**
    * CNPJ válido: 14 posições, 12 alfanuméricas + 2 dígitos verificadores (formato numérico
    * tradicional e o alfanumérico da RFB a partir de 2026). Valor de cada caractere = código ASCII − 48.
    */
   static boolean cnpjValido(String cnpj) {
       String n = Security.BlindIndex.normalizeCnpj(cnpj);
       if (n == null || !n.matches("[0-9A-Z]{12}[0-9]{2}")) return false;
       if (n.chars().distinct().count() == 1) return false;            // 00000000000000, 11111111111111...
       int[] p1 = {5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
       int[] p2 = {6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
       int s = 0;
       for (int i = 0; i < 12; i++) s += (n.charAt(i) - '0') * p1[i];
       int d1 = s % 11 < 2 ? 0 : 11 - s % 11;
       s = 0;
       for (int i = 0; i < 13; i++) s += (n.charAt(i) - '0') * p2[i];
       int d2 = s % 11 < 2 ? 0 : 11 - s % 11;
       return n.charAt(12) - '0' == d1 && n.charAt(13) - '0' == d2;
   }

   /**
    * Número do endereço: vazio, "S/N" ou "SN" ⇒ 0 (sem número; a coluna é inteira).
    * Outro texto não numérico ⇒ IllegalArgumentException (vira 400).
    */
   static int lerNumero(JsonObject o) {
       String v = strOuVazio(o, "numero");
       String sem = v.replaceAll("[\\s/.]", "").toUpperCase(java.util.Locale.ROOT);
       if (sem.isEmpty() || "SN".equals(sem)) return 0;
       try {
           int n = Integer.parseInt(v.replaceAll("\\s", ""));
           if (n < 0) throw new NumberFormatException();
           return n;
       } catch (NumberFormatException e) {
           throw new IllegalArgumentException("Número do endereço inválido: use só dígitos ou \"S/N\".");
       }
   }

   /** Valida os campos comuns de create/update; devolve a mensagem do erro ou null se ok. */
   private static String validarCampos(JsonObject o) {
       if (strOuVazio(o, "nome").isEmpty()) return "Informe o nome do parceiro.";
       if (strOuVazio(o, "nome").length() > 100) return "Nome muito longo (máx. 100 caracteres).";
       String cnpj = strOuVazio(o, "cnpj");
       if (cnpj.isEmpty()) return "Informe o CNPJ.";
       if (!cnpjValido(cnpj)) return "CNPJ inválido (confira os dígitos verificadores).";
       String email = strOuVazio(o, "email");
       if (!email.isEmpty() && !EMAIL.matcher(email).matches()) return "E-mail inválido.";
       return null;
   }

   /** Monta o bean a partir do JSON já validado. */
   private Parceiro montarParceiro(JsonObject o, int id, boolean situacao) {
       Parceiro parceiro = new Parceiro(
           id,
           strOuVazio(o, "nome"),
           str(o, "usuario"),
           str(o, "senha"),
           strOuVazio(o, "nivel"),
           situacao,
           strOuVazio(o, "email"),
           strOuVazio(o, "telefone"),
           strOuVazio(o, "cep"),
           lerNumero(o),
           strOuVazio(o, "complemento"),
           strOuVazio(o, "cnpj"),
           strOuVazio(o, "razaosocial"),
           strOuVazio(o, "inscricaoestadual"),
           str(o, "site")
       );
       parceiro.setTipoParceiro(lerTipo(o));
       lerEndereco(o, parceiro);
       return parceiro;
   }

   /* ----------------------------- CREATE ----------------------------- */
   private void handleCreate(JsonObject jsonObject, HttpServletResponse response) throws IOException {
    try {
         String erro = validarCampos(jsonObject);
         if (erro != null) {
             writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, erro, "#alerta");
             return;
         }
         String cnpj = strOuVazio(jsonObject, "cnpj");

         // Verificação  existencia de  cnpj
             if (parceiroDao.existeCNPJ(cnpj)) {
                writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false,
                        "CNPJ já cadastrado.", "#alerta");
                return;
            }

        Parceiro parceiro = montarParceiro(jsonObject, 0, true);
        parceiro.setTipoParceiro(lerTipo(jsonObject));
        lerEndereco(jsonObject, parceiro);

        parceiroDao.addParceiro(parceiro);

        writeJson(response, HttpServletResponse.SC_OK, true, "Parceiro cadastrado com sucesso!", null);
    } catch (IllegalArgumentException e) {
        writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, e.getMessage(), "#alerta");
    } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerParceiro.class, "Falha tratada em ControllerParceiro.", e);
        System.out.println(" Erro gerencial do sistema" + cod);
        writeJson(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, false, "Erro no cadastro",null);
    }
}
   /********************************** Update**************************************/
   private void handleUpdate(JsonObject jsonObject, HttpServletResponse response) throws IOException {
    try {
         int id;
         try {
             id = Integer.parseInt(strOuVazio(jsonObject, "idPessoa"));
         } catch (NumberFormatException e) {
             writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, "Parceiro inválido.", "#alerta");
             return;
         }
         Parceiro atual = parceiroDao.getParceiroById(id);
         if (atual == null) {
             writeJson(response, HttpServletResponse.SC_NOT_FOUND, false, "Parceiro não encontrado.", "#alerta");
             return;
         }
         String erro = validarCampos(jsonObject);
         if (erro != null) {
             writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, erro, "#alerta");
             return;
         }
         // E2E bug 13: o CNPJ não pode ser de outro parceiro (o próprio id não conta).
         if (parceiroDao.existeCNPJEmOutroParceiro(strOuVazio(jsonObject, "cnpj"), id)) {
             writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false,
                     "CNPJ já cadastrado em outro parceiro.", "#alerta");
             return;
         }
         // situacao ausente ⇒ mantém a gravada
         String sit = str(jsonObject, "situacao");
         boolean situacao = sit == null ? atual.isSituacaoPessoa() : Boolean.parseBoolean(sit.trim());

        Parceiro parceiro = montarParceiro(jsonObject, id, situacao);

        parceiroDao.updateParceiro(parceiro);

        writeJson(response, HttpServletResponse.SC_OK, true, "Parceiro atualizado com sucesso!", null);
    } catch (IllegalArgumentException e) {
        writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false, e.getMessage(), "#alerta");
    } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerParceiro.class, "Falha tratada em ControllerParceiro.", e);
        System.out.println(" Erro gerencial do sistema" + cod);
        writeJson(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, false, "Erro no cadastro",null);
    }
}
   /* -----------------------------  Desativar ----------------------------- */
   private void handleDelete(JsonObject jsonObject, HttpServletResponse response) throws IOException {
    try {
         int Idpessoa =  Integer.parseInt(jsonObject.get("idPessoa").getAsString());
         Boolean situacao = Boolean.valueOf(jsonObject.get("situacao").getAsString());
         
         // Analisando situacao
          System.out.println("id"+ Idpessoa +" situacao:" +situacao);
           situacao = !situacao;
         
        parceiroDao.deleteParceiro(Idpessoa, situacao);

        writeJson(response, HttpServletResponse.SC_OK, true, "Parceiro Desativado com sucesso!", null);
    } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerParceiro.class, "Falha tratada em ControllerParceiro.", e);
        System.out.println(" Erro gerencial do sistema" + cod);
        writeJson(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, false, "Erro no cadastro",null);
    }
}
      /* ----------------------------- Dados ----------------------------- */
  private void handleDados(JsonObject jsonObject, HttpServletResponse response) throws IOException {
    response.setContentType("application/json");
    PrintWriter out = response.getWriter();

    try {
        int total = parceiroDao.contarTodos();
        int ativos = parceiroDao.contarPorSituacao(true);
        int inativos = parceiroDao.contarPorSituacao(false);

        // Criando JSON de resposta
        JsonObject resultado = new JsonObject();
        resultado.addProperty("total", total);
        resultado.addProperty("ativos", ativos);
        resultado.addProperty("inativos", inativos);
        resultado.addProperty("parceiros", parceiroDao.contarPorTipo("PARCEIRO"));
        resultado.addProperty("fornecedores", parceiroDao.contarPorTipo("FORNECEDOR"));
        resultado.addProperty("insumos", parceiroDao.contarPorTipo("INSUMO"));

        out.print(resultado.toString());

    } catch (Exception e) {
            // P1-15/P2-20: pilha completa no log; ao usuário vai só o código.
            String cod = Util.LogUtil.erro(ControllerParceiro.class, "Falha tratada em ControllerParceiro.", e);
        System.err.println("Erro ao obter dados de parceiros: " + cod);

        // Erro formatado
        JsonObject erro = new JsonObject();
        erro.addProperty("sucesso", false);
        erro.addProperty("msg", "Erro ao obter dados do sistema.");

        response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        out.print(erro.toString());
    } finally {
        out.flush();
        out.close();
    }
}

    
}
