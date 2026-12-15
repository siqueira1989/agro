package Filter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Transporte seguro e cabeçalhos de segurança.
 *
 * <ul>
 *   <li>AGRO_REQUIRE_HTTPS=true: requisições HTTP são redirecionadas (GET) ou
 *       recusadas (demais métodos) — nada de CNPJ/valores trafegando em claro.</li>
 *   <li>AGRO_TRUST_PROXY=true: considera X-Forwarded-Proto quando o TLS termina
 *       num proxy reverso (nginx/HAProxy/ALB). Só ative atrás de um proxy que
 *       sobrescreva esse cabeçalho.</li>
 *   <li>HSTS em toda resposta HTTPS; nosniff, anti-framing, Referrer-Policy.</li>
 *   <li>Cache-Control: no-store nas respostas dinâmicas (dados financeiros e
 *       pessoais não ficam em cache de navegador/proxy).</li>
 * </ul>
 * A versão de TLS/cifras/troca de chaves (inclusive híbrida pós-quântica) é
 * configurada no conector/proxy: ver docs/seguranca/.
 */
public class SecurityHeadersFilter implements Filter {

    private boolean requireHttps;
    private boolean trustProxy;
    private String publicHost;

    @Override
    public void init(FilterConfig cfg) throws ServletException {
        requireHttps = flag("agro.require.https", "AGRO_REQUIRE_HTTPS");
        trustProxy = flag("agro.trust.proxy", "AGRO_TRUST_PROXY");
        // Host fixo para o redirecionamento (evita redirect aberto via cabeçalho Host forjado)
        publicHost = valor("agro.public.host", "AGRO_PUBLIC_HOST");
    }

    /** -Dprop → variável de ambiente → agro.properties (Util.ConfigUtil). */
    private static String valor(String prop, String env) {
        String v = System.getProperty(prop);
        if (v == null || v.isBlank()) v = System.getenv(env);
        if (v == null || v.isBlank()) v = Util.ConfigUtil.get(prop, null);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static boolean flag(String prop, String env) {
        return "true".equalsIgnoreCase(valor(prop, env));
    }

    static boolean isSeguro(HttpServletRequest req, boolean trustProxy) {
        if (req.isSecure()) return true;
        return trustProxy && "https".equalsIgnoreCase(req.getHeader("X-Forwarded-Proto"));
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        boolean seguro = isSeguro(req, trustProxy);

        if (requireHttps && !seguro) {
            if ("GET".equalsIgnoreCase(req.getMethod()) || "HEAD".equalsIgnoreCase(req.getMethod())) {
                String host = (publicHost != null && !publicHost.isBlank()) ? publicHost.trim() : req.getServerName();
                String qs = req.getQueryString();
                resp.sendRedirect("https://" + host + req.getRequestURI() + (qs != null ? "?" + qs : ""));
            } else {
                resp.sendError(HttpServletResponse.SC_FORBIDDEN, "HTTPS obrigatório.");
            }
            return;
        }

        if (seguro) {
            resp.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
        resp.setHeader("X-Content-Type-Options", "nosniff");
        resp.setHeader("X-Frame-Options", "SAMEORIGIN");
        resp.setHeader("Referrer-Policy", "same-origin");
        resp.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        resp.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        // CSP (auditoria 15/12/2026). As telas ainda usam onclick inline e <script> inline, por isso
        // 'unsafe-inline' em script-src; o restante bloqueia exfiltração (connect-src/form-action),
        // plugins (object-src), <base> forjado e embutir o sistema em site de terceiros.
        resp.setHeader("Content-Security-Policy",
            "default-src 'self'; "
          + "script-src 'self' 'unsafe-inline' https://code.jquery.com https://cdn.jsdelivr.net https://cdnjs.cloudflare.com https://cdn.datatables.net; "
          + "style-src 'self' 'unsafe-inline' https://cdn.jsdelivr.net https://cdnjs.cloudflare.com https://cdn.datatables.net https://fonts.googleapis.com; "
          + "font-src 'self' data: https://cdn.jsdelivr.net https://cdnjs.cloudflare.com https://fonts.gstatic.com; "
          + "img-src 'self' data: blob:; connect-src 'self'; object-src 'none'; base-uri 'self'; "
          + "form-action 'self'; frame-ancestors 'self'");

        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (!path.startsWith("/CSS/") && !path.startsWith("/JS/")) {
            resp.setHeader("Cache-Control", "no-store");
            resp.setHeader("Pragma", "no-cache");
        }
        chain.doFilter(request, response);
    }

    @Override
    public void destroy() {}
}
