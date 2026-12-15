package Controller;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Batimento da sessão (keep-alive) usado pelo controle de inatividade do front-end.
 * Passa pelo AuthFilter: sem sessão devolve 401, com sessão renova o prazo do servidor.
 * Devolve só o tempo restante, nenhum dado do usuário.
 */
@WebServlet("/SessaoServlet")
public class SessaoServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        HttpSession s = req.getSession(false);
        int restante = s == null ? 0 : s.getMaxInactiveInterval();
        resp.setContentType("application/json");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.getWriter().print("{\"ok\":true,\"restanteSeg\":" + restante + "}");
    }
}
