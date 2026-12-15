package Util;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

/**
 * Proteção CSRF para as chamadas AJAX (auditoria de segurança de 15/12/2026).
 *
 * <p><b>Padrão:</b> token sincronizado + cookie legível pelo JS. O servidor guarda um token
 * aleatório na sessão e o publica no cookie {@code XSRF-TOKEN} (sem HttpOnly, de propósito).
 * O {@code main.js} copia o valor para o cabeçalho {@code X-CSRF-Token} em todo POST/PUT/PATCH/DELETE.
 * Um site de terceiros não consegue ler o cookie (mesma origem) nem forjar o cabeçalho
 * customizado sem passar por CORS. Além do token, confere {@code Origin}/{@code Referer}.
 * O cookie de sessão já usa {@code SameSite=Lax} (defesa em profundidade).</p>
 */
public final class CsrfUtil {

    public static final String ATRIBUTO = "csrfToken";
    public static final String COOKIE = "XSRF-TOKEN";
    public static final String CABECALHO = "X-CSRF-Token";
    private static final Set<String> METODOS_SEGUROS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final SecureRandom RNG = new SecureRandom();

    private CsrfUtil() { }

    /** Token da sessão; cria se não existir. */
    public static String token(HttpSession sessao) {
        Object t = sessao.getAttribute(ATRIBUTO);
        if (t instanceof String) return (String) t;
        byte[] b = new byte[32];
        RNG.nextBytes(b);
        String novo = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        sessao.setAttribute(ATRIBUTO, novo);
        return novo;
    }

    /** Publica o token no cookie legível pelo JS, se ainda não estiver igual. */
    public static void publicarCookie(HttpServletRequest req, HttpServletResponse res, HttpSession sessao) {
        String tk = token(sessao);
        if (tk.equals(valorCookie(req))) return;
        res.addHeader("Set-Cookie", COOKIE + "=" + tk + "; Path=" + req.getContextPath() + "/; SameSite=Lax"
                + (req.isSecure() ? "; Secure" : ""));
    }

    public static boolean metodoExigeToken(String metodo) {
        return !METODOS_SEGUROS.contains(metodo.toUpperCase());
    }

    /** true se o cabeçalho confere com o token da sessão e a origem é a própria aplicação. */
    public static boolean valido(HttpServletRequest req, HttpSession sessao) {
        String esperado = token(sessao);
        String recebido = req.getHeader(CABECALHO);
        if (recebido == null) return false;
        boolean igual = MessageDigest.isEqual(esperado.getBytes(StandardCharsets.UTF_8),
                recebido.getBytes(StandardCharsets.UTF_8));
        return igual && origemConfere(req);
    }

    private static boolean origemConfere(HttpServletRequest req) {
        String origem = req.getHeader("Origin");
        if (origem == null || origem.isBlank()) origem = req.getHeader("Referer");
        if (origem == null || origem.isBlank()) return true;   // clientes sem navegador (curl) já passaram pelo token
        try {
            URI u = URI.create(origem);
            String hostOrigem = u.getHost() == null ? "" : u.getHost();
            int portaOrigem = u.getPort();
            String host = req.getServerName();
            int porta = req.getServerPort();
            boolean mesmoHost = hostOrigem.equalsIgnoreCase(host);
            boolean mesmaPorta = portaOrigem == -1 || portaOrigem == porta
                    || (portaOrigem == 80 && !req.isSecure() && porta == 80) || (portaOrigem == 443 && porta == 443);
            return mesmoHost && mesmaPorta;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String valorCookie(HttpServletRequest req) {
        if (req.getCookies() == null) return null;
        for (jakarta.servlet.http.Cookie c : req.getCookies()) {
            if (COOKIE.equals(c.getName())) return c.getValue();
        }
        return null;
    }
}
