package Controller;

import Model.Dao.PessoaDAO;
import Model.Model.Pessoa;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

public class LoginServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private final Gson gson = new Gson();
    private PessoaDAO pessoaDAO;

    @Override
    public void init() {
        pessoaDAO = new PessoaDAO();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        HttpSession session = req.getSession(false);
        if (session != null && session.getAttribute("usuarioLogado") != null) {
            resp.sendRedirect(req.getContextPath() + "/view/admin/index.jsp");
        } else {
            resp.sendRedirect(req.getContextPath() + "/login.jsp");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.setCharacterEncoding(StandardCharsets.UTF_8.name());

        // Corpo do login é minúsculo: limita a leitura (a rota é pública e não passa pelo filtro de tamanho).
        StringBuilder json = new StringBuilder();
        try (BufferedReader reader = req.getReader()) {
            char[] buf = new char[512];
            int n;
            while ((n = reader.read(buf)) != -1) {
                json.append(buf, 0, n);
                if (json.length() > 4096) {
                    writeJson(resp, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, false, "Requisição inválida.");
                    return;
                }
            }
        }

        JsonObject jo;
        try {
            jo = gson.fromJson(json.toString(), JsonObject.class);
        } catch (RuntimeException e) {
            jo = null;
        }
        if (jo == null) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, false, "Requisição inválida.");
            return;
        }
        String usuario = jo.has("usuario") && !jo.get("usuario").isJsonNull()
                ? jo.get("usuario").getAsString() : null;
        String senha = jo.has("senha") && !jo.get("senha").isJsonNull()
                ? jo.get("senha").getAsString() : null;

        if (usuario == null || usuario.isBlank() || senha == null || senha.isBlank()) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, false, "Usuário e senha são obrigatórios.");
            return;
        }
        if (usuario.length() > 100 || senha.length() > 200) {
            writeJson(resp, HttpServletResponse.SC_UNAUTHORIZED, false, MSG_INVALIDO);
            return;
        }

        // Força bruta: bloqueio temporário por usuário e por IP (Util.LoginThrottle).
        String ip = req.getRemoteAddr();
        long espera = Util.LoginThrottle.segundosBloqueado(usuario, ip);
        if (espera > 0) {
            resp.setHeader("Retry-After", String.valueOf(espera));
            writeJson(resp, 429, false, "Muitas tentativas de login. Tente novamente em "
                    + ((espera + 59) / 60) + " minuto(s).");
            return;
        }

        try {
            Pessoa credenciais = new Pessoa();
            credenciais.setUsuarioPessoa(usuario.trim());
            credenciais.setSenhaPessoa(senha);

            Pessoa pessoaLogada = pessoaDAO.validarUsuario(credenciais);

            // Mensagem única para senha errada, usuário inexistente, inativo ou sem nível de acesso:
            // evita enumeração de contas. O motivo real vai só para o log.
            if (pessoaLogada == null) {
                Util.LoginThrottle.falhou(usuario, ip);
                writeJson(resp, HttpServletResponse.SC_UNAUTHORIZED, false, MSG_INVALIDO);
                return;
            }
            if (!pessoaLogada.isSituacaoPessoa() || !Filter.AuthFilter.nivelPermitido(pessoaLogada.getNivelPessoa())) {
                Util.LogUtil.aviso(LoginServlet.class, "Login recusado (usuário inativo ou nível sem acesso: "
                        + pessoaLogada.getNivelPessoa() + ").", null);
                Util.LoginThrottle.falhou(usuario, ip);
                writeJson(resp, HttpServletResponse.SC_UNAUTHORIZED, false, MSG_INVALIDO);
                return;
            }

            Util.LoginThrottle.sucesso(usuario);
            HttpSession session = req.getSession(true);
            req.changeSessionId();   // evita fixação de sessão: novo id após autenticar
            session.setAttribute("usuarioLogado", pessoaLogada);
            session.setMaxInactiveInterval(20 * 60);
            Util.CsrfUtil.token(session);   // token CSRF nasce com a sessão

            writeJson(resp, HttpServletResponse.SC_OK, true, "Login realizado com sucesso.");

        } catch (SQLException e) {
            Util.LogUtil.erro(LoginServlet.class, "Falha no login.", e);
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, false,
                    "Erro ao realizar login. Tente novamente.");
        }
    }

    private static final String MSG_INVALIDO = "Usuário ou senha inválidos.";

    private void writeJson(HttpServletResponse resp, int status, boolean ok, String msg) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> payload = new HashMap<>();
        payload.put("ok", ok);
        payload.put("msg", msg);
        resp.setStatus(status);
        try (PrintWriter out = resp.getWriter()) {
            out.print(gson.toJson(payload));
            out.flush();
        }
    }
}
