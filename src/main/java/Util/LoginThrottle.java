package Util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Proteção contra força bruta no login (auditoria de segurança de 15/12/2026).
 *
 * <p>Conta falhas por <b>usuário</b> e por <b>IP</b> numa janela deslizante. Ao atingir o
 * limite, o login fica bloqueado por um tempo (HTTP 429 com {@code Retry-After}),
 * mesmo que a senha correta seja enviada: o bloqueio impede o teste de senhas em
 * série. Estado em memória (uma instância do Tomcat); atrás de um balanceador com
 * várias instâncias, mover o contador para o banco ou para um cache compartilhado.</p>
 *
 * <p>Parâmetros em {@code agro.properties}: {@code seguranca.login.maxFalhas} (padrão 5),
 * {@code seguranca.login.janelaMin} (15) e {@code seguranca.login.bloqueioMin} (15).</p>
 */
public final class LoginThrottle {

    private static final class Registro {
        int falhas;
        long inicioJanela;
        long bloqueadoAte;
    }

    private static final Map<String, Registro> ESTADO = new ConcurrentHashMap<>();
    private static final int LIMITE_ENTRADAS = 20_000;

    private LoginThrottle() { }

    private static int maxFalhas()  { return ConfigUtil.getInt("seguranca.login.maxFalhas", 5); }
    private static long janelaMs()   { return ConfigUtil.getInt("seguranca.login.janelaMin", 15) * 60_000L; }
    private static long bloqueioMs() { return ConfigUtil.getInt("seguranca.login.bloqueioMin", 15) * 60_000L; }

    private static String chaveUsuario(String usuario) {
        return "u:" + (usuario == null ? "" : usuario.trim().toLowerCase());
    }

    private static String chaveIp(String ip) { return "i:" + ip; }

    /** Segundos restantes de bloqueio para o par usuário/IP; 0 se liberado. */
    public static long segundosBloqueado(String usuario, String ip) {
        long agora = System.currentTimeMillis();
        long ate = Math.max(bloqueadoAte(chaveUsuario(usuario), agora), bloqueadoAte(chaveIp(ip), agora));
        return ate > agora ? Math.max(1, (ate - agora + 999) / 1000) : 0;
    }

    private static long bloqueadoAte(String chave, long agora) {
        Registro r = ESTADO.get(chave);
        return r == null ? 0 : r.bloqueadoAte;
    }

    /** Registra uma falha de autenticação. */
    public static void falhou(String usuario, String ip) {
        limpezaSeNecessario();
        registrar(chaveUsuario(usuario), maxFalhas());
        // O limite por IP é maior: vários usuários legítimos podem sair do mesmo NAT.
        registrar(chaveIp(ip), maxFalhas() * 4);
    }

    private static void registrar(String chave, int limite) {
        long agora = System.currentTimeMillis();
        ESTADO.compute(chave, (k, r) -> {
            if (r == null) r = new Registro();
            if (agora - r.inicioJanela > janelaMs()) { r.falhas = 0; r.inicioJanela = agora; }
            r.falhas++;
            if (r.falhas >= limite) { r.bloqueadoAte = agora + bloqueioMs(); r.falhas = 0; r.inicioJanela = agora; }
            return r;
        });
    }

    /** Login bem-sucedido: zera o contador do usuário (o do IP expira sozinho). */
    public static void sucesso(String usuario) {
        ESTADO.remove(chaveUsuario(usuario));
    }

    private static void limpezaSeNecessario() {
        if (ESTADO.size() < LIMITE_ENTRADAS) return;
        long agora = System.currentTimeMillis();
        ESTADO.entrySet().removeIf(e -> e.getValue().bloqueadoAte < agora
                && agora - e.getValue().inicioJanela > janelaMs());
    }
}
