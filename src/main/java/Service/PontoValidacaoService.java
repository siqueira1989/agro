package Service;

import Model.Dao.EscalaCltDAO;
import Model.Dao.ParametroJornadaDAO;
import Model.Dao.PontoEletronicoDAO;
import Model.Model.ParametroJornada;
import Model.Model.PontoEletronico;
import Service.PontoRegras.Aviso;
import Util.PostgresConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Gancho do lançamento de ponto do CLT (V40): cruza o ponto com a escala 5x2 e a jornada vigente.
 * Colaborador SEM ESCALA (ou que não é CLT) NÃO é validado nem bloqueado: só recebe o aviso de escala ausente.
 */
public class PontoValidacaoService {

    public static final Set<String> MOTIVOS = Set.of("EXTRA", "PRODUCAO");

    /** Impede a gravação até o usuário informar o motivo (400) ou confirmar os alertas (409). */
    public static class Bloqueio extends RuntimeException {
        public final int status;
        public final boolean requerMotivo;
        public final List<Aviso> avisos;
        public Bloqueio(int status, String msg, boolean requerMotivo, List<Aviso> avisos) {
            super(msg);
            this.status = status; this.requerMotivo = requerMotivo; this.avisos = avisos;
        }
    }

    public static final class Resultado {
        public boolean semEscala;     // CLT sem escala: só alerta
        public boolean folga;         // dia de folga da escala → exige motivo
        public String motivo;         // EXTRA | PRODUCAO quando folga
    }

    private final EscalaCltDAO escalaDAO = new EscalaCltDAO();
    private final ParametroJornadaDAO paramDAO = new ParametroJornadaDAO();
    private final PontoEletronicoDAO pontoDAO = new PontoEletronicoDAO();

    /**
     * @param hip      ponto como ficará depois do lançamento (totalMinutos já calculado)
     * @param motivo   motivo informado (EXTRA|PRODUCAO) ou null
     * @param confirmar usuário já confirmou os alertas
     * @throws Bloqueio quando falta motivo (dia de folga) ou há alertas sem confirmação
     */
    public Resultado avaliar(PontoEletronico hip, String motivo, boolean confirmar) throws SQLException {
        Resultado r = new Resultado();
        LocalDate d = hip.getDataRegistro();
        try (Connection c = new PostgresConnection().getConnection()) {
            if (!ehCLT(c, hip.getIdFuncionario())) return r;
            Boolean folga = escalaDAO.folgaNoDia(c, hip.getIdFuncionario(), d);
            boolean comEscala = folga != null;
            r.semEscala = !comEscala;
            // V41: CLT sem escala também recebe os alertas gerais (teto, intra e interjornada), nunca bloqueio de motivo
            if (!comEscala && !"SIM".equals(Model.Dao.ParametroFolhaChaveDAO.valor("validacao_sem_escala"))) return r;
            r.folga = comEscala && folga;

            List<PontoEletronico> viz = new ArrayList<>();
            PontoEletronico existente = null;
            for (PontoEletronico p : pontoDAO.listarEntre(hip.getIdFuncionario(), d.minusDays(7), d.plusDays(7))) {
                if (hip.getIdPonto() > 0 && p.getIdPonto() == hip.getIdPonto()) continue;
                if (p.getDataRegistro().equals(d)) existente = p;
                viz.add(p);
            }
            if (comEscala && folga) r.motivo = exigirMotivo(motivo, existente != null ? existente.getMotivoFolga() : null);
            ParametroJornada par = paramDAO.vigenteEm(d);
            List<Aviso> avisos = PontoRegras.avaliar(hip, viz, par, comEscala);
            if (!avisos.isEmpty() && !confirmar) {
                throw new Bloqueio(409, "Há alertas neste lançamento. Confirme para gravar assim mesmo.", false, avisos);
            }
        }
        return r;
    }

    /** Dia de folga da escala: o ponto só entra com motivo EXTRA ou PRODUCAO (informado agora ou já gravado no dia). */
    public static String exigirMotivo(String informado, String jaGravado) {
        String m = informado != null && !informado.isBlank() ? informado.trim().toUpperCase() : jaGravado;
        if (m == null) {
            throw new Bloqueio(400, "Este dia é de FOLGA na escala do colaborador. Informe o motivo do trabalho "
                    + "na folga: EXTRA (hora extra) ou PRODUCAO (por caixa).", true, List.of());
        }
        if (!MOTIVOS.contains(m)) {
            throw new Bloqueio(400, "Motivo inválido para trabalho na folga: use EXTRA ou PRODUCAO.", true, List.of());
        }
        return m;
    }

    private boolean ehCLT(Connection c, int id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM funcionarioclt WHERE idpessoa = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }
}
