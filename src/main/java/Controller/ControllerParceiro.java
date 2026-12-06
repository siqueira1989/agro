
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

        JsonObject jsonObject = gson.fromJson(json.toString(), JsonObject.class);
        String acao = jsonObject.get("acao").getAsString();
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
   private void handleCreate(JsonObject jsonObject, HttpServletResponse response) throws IOException {
    try {
         String cnpj=  jsonObject.get("cnpj").getAsString();
         
         // Verificação  existencia de  cnpj
             if (parceiroDao.existeCNPJ(cnpj)) {
                writeJson(response, HttpServletResponse.SC_BAD_REQUEST, false,
                        "CNPJ já cadastrado.", "#alerta");
                return;
            }
         
        Parceiro parceiro = new Parceiro(
            0,
            jsonObject.get("nome").getAsString(),
            jsonObject.has("usuario") ? jsonObject.get("usuario").getAsString() : null,
            jsonObject.has("senha") ? jsonObject.get("senha").getAsString() : null,
            jsonObject.get("nivel").getAsString(),
            true, // ou use jsonObject.get("situacao").getAsBoolean() se enviar no JSON
            jsonObject.get("email").getAsString(),
            jsonObject.get("telefone").getAsString(), // telefonePessoa (adicione se enviar no JSON)
            jsonObject.get("cep").getAsString(),
            jsonObject.get("numero").getAsInt(),
            jsonObject.get("complemento").getAsString(),
            cnpj,
            jsonObject.get("razaosocial").getAsString(),
            jsonObject.get("inscricaoestadual").getAsString(),
            jsonObject.has("site") && !jsonObject.get("site").isJsonNull() ? jsonObject.get("site").getAsString() : null
        );
        parceiro.setTipoParceiro(lerTipo(jsonObject));
        lerEndereco(jsonObject, parceiro);

        parceiroDao.addParceiro(parceiro);

        writeJson(response, HttpServletResponse.SC_OK, true, "Parceiro cadastrado com sucesso!", null);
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
         String cnpj=  jsonObject.get("cnpj").getAsString();
        
         
        Parceiro parceiro = new Parceiro(
            jsonObject.get("idPessoa").getAsInt(),
            jsonObject.get("nome").getAsString(),
            jsonObject.has("usuario") ? jsonObject.get("usuario").getAsString() : null,
            jsonObject.has("senha") ? jsonObject.get("senha").getAsString() : null,
            jsonObject.get("nivel").getAsString(),
            jsonObject.get("situacao").getAsBoolean(), // ou use jsonObject.get("situacao").getAsBoolean() se enviar no JSON
            jsonObject.get("email").getAsString(),
            jsonObject.get("telefone").getAsString(), // telefonePessoa (adicione se enviar no JSON)
            jsonObject.get("cep").getAsString(),
            jsonObject.get("numero").getAsInt(),
            jsonObject.get("complemento").getAsString(),
            cnpj,
            jsonObject.get("razaosocial").getAsString(),
            jsonObject.get("inscricaoestadual").getAsString(),
            jsonObject.has("site") && !jsonObject.get("site").isJsonNull() ? jsonObject.get("site").getAsString() : null
        );
        parceiro.setTipoParceiro(lerTipo(jsonObject));
        lerEndereco(jsonObject, parceiro);

        parceiroDao.updateParceiro(parceiro);

        writeJson(response, HttpServletResponse.SC_OK, true, "Parceiro atualizado com sucesso!", null);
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
