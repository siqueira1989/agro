package Model.Dao;

import Service.EscalaRegras;
import Service.EscalaRegras.Cabecalho;
import Util.PostgresConnection;
import Util.TransacaoUtil;

import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/** Escalas 5x2 do CLT (tabelas escala_clt e escala_clt_dia, V40). */
public class EscalaCltDAO {

    public record Linha(int idEscala, int idpessoa, Cabecalho cab) { }

    // ───────────────────────── leitura ─────────────────────────

    /** Cabeçalhos da pessoa (ou de todas, se idpessoa null) que tocam o intervalo [de, ate]. */
    public List<Linha> cabecalhos(Connection c, Integer idpessoa, LocalDate de, LocalDate ate) throws SQLException {
        String sql = "SELECT id_escala, idpessoa, modo, folga1, folga2, turma, vigencia_inicio, vigencia_fim "
                   + "FROM escala_clt WHERE vigencia_inicio <= ? AND (vigencia_fim IS NULL OR vigencia_fim >= ?) "
                   + (idpessoa != null ? "AND idpessoa = ? " : "")
                   + "ORDER BY idpessoa, vigencia_inicio";
        List<Linha> l = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(ate));
            ps.setDate(2, Date.valueOf(de));
            if (idpessoa != null) ps.setInt(3, idpessoa);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Integer f1 = rs.getObject(4) != null ? rs.getInt(4) : null;
                    Integer f2 = rs.getObject(5) != null ? rs.getInt(5) : null;
                    Date fim = rs.getDate(8);
                    l.add(new Linha(rs.getInt(1), rs.getInt(2), new Cabecalho(rs.getString(3), f1, f2,
                            rs.getDate(7).toLocalDate(), fim != null ? fim.toLocalDate() : null, rs.getString(6))));
                }
            }
        }
        return l;
    }

    /** Ajustes dia a dia (pessoa → data → TRABALHO|FOLGA). */
    public Map<Integer, Map<LocalDate, String>> dias(Connection c, Integer idpessoa, LocalDate de, LocalDate ate) throws SQLException {
        String sql = "SELECT idpessoa, data, tipo FROM escala_clt_dia WHERE data BETWEEN ? AND ? "
                   + (idpessoa != null ? "AND idpessoa = ?" : "");
        Map<Integer, Map<LocalDate, String>> m = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(de));
            ps.setDate(2, Date.valueOf(ate));
            if (idpessoa != null) ps.setInt(3, idpessoa);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) m.computeIfAbsent(rs.getInt(1), k -> new HashMap<>())
                        .put(rs.getDate(2).toLocalDate(), rs.getString(3));
            }
        }
        return m;
    }

    /** Escala efetiva da pessoa no intervalo: só as datas cobertas por alguma escala (true = folga). */
    public SortedMap<LocalDate, Boolean> efetivo(Connection c, int idpessoa, LocalDate de, LocalDate ate) throws SQLException {
        List<Linha> cabs = cabecalhos(c, idpessoa, de, ate);
        Map<LocalDate, String> ov = dias(c, idpessoa, de, ate).getOrDefault(idpessoa, Map.of());
        SortedMap<LocalDate, Boolean> out = new TreeMap<>();
        for (LocalDate d = de; !d.isAfter(ate); d = d.plusDays(1)) {
            Boolean f = resolver(cabs, ov, d);
            if (f != null) out.put(d, f);
        }
        return out;
    }

    /** Escala efetiva da pessoa (conexão própria) — usada pela folha. */
    public SortedMap<LocalDate, Boolean> efetivo(int idpessoa, LocalDate de, LocalDate ate) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            return efetivo(c, idpessoa, de, ate);
        }
    }

    private Boolean resolver(List<Linha> cabs, Map<LocalDate, String> ov, LocalDate d) {
        Linha melhor = null;
        for (Linha l : cabs) {
            if (l.cab().cobre(d) && (melhor == null || l.cab().inicio().isAfter(melhor.cab().inicio()))) melhor = l;
        }
        return melhor == null ? null : EscalaRegras.folgaNoDia(melhor.cab(), ov, d);
    }

    /** true = dia de folga; false = dia de trabalho; null = colaborador SEM ESCALA nesta data. */
    public Boolean folgaNoDia(Connection c, int idpessoa, LocalDate d) throws SQLException {
        List<Linha> cabs = cabecalhos(c, idpessoa, d, d);
        if (cabs.isEmpty()) return null;
        return resolver(cabs, dias(c, idpessoa, d, d).getOrDefault(idpessoa, Map.of()), d);
    }

    /** Escala vigente hoje ou futura (para o selo): idpessoa → cabeçalho mais próximo. */
    public Map<Integer, Cabecalho> resumo(Connection c, LocalDate hoje) throws SQLException {
        String sql = "SELECT id_escala, idpessoa, modo, folga1, folga2, turma, vigencia_inicio, vigencia_fim "
                   + "FROM escala_clt WHERE vigencia_fim IS NULL OR vigencia_fim >= ? ORDER BY idpessoa, vigencia_inicio";
        Map<Integer, Cabecalho> m = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(hoje));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Integer f1 = rs.getObject(4) != null ? rs.getInt(4) : null;
                    Integer f2 = rs.getObject(5) != null ? rs.getInt(5) : null;
                    Date fim = rs.getDate(8);
                    Cabecalho cab = new Cabecalho(rs.getString(3), f1, f2, rs.getDate(7).toLocalDate(),
                            fim != null ? fim.toLocalDate() : null, rs.getString(6));
                    Cabecalho atual = m.get(rs.getInt(2));
                    // prefere a que cobre hoje; senão a mais próxima
                    if (atual == null || (cab.cobre(hoje) && !atual.cobre(hoje))) m.put(rs.getInt(2), cab);
                }
            }
        }
        return m;
    }

    /** Dias de trabalho seguidos imediatamente antes de {@code antesDe} (para continuar um revezamento). */
    public int corridaAntes(Connection c, int idpessoa, LocalDate antesDe, int max) throws SQLException {
        SortedMap<LocalDate, Boolean> ef = efetivo(c, idpessoa, antesDe.minusDays(max), antesDe.minusDays(1));
        int n = 0;
        for (LocalDate d = antesDe.minusDays(1); n < max; d = d.minusDays(1)) {
            Boolean f = ef.get(d);
            if (f == null || f) break;
            n++;
        }
        return n;
    }

    // ───────────────────────── escrita ─────────────────────────

    /** Encerra a escala em vigor na véspera de {@code inicio}; recusa se a vigente começa em/depois da data. */
    private void encerrarVigente(Connection c, int idpessoa, LocalDate inicio) throws SQLException {
        for (Linha l : cabecalhos(c, idpessoa, inicio, LocalDate.of(9999, 12, 31))) {
            if (!l.cab().inicio().isBefore(inicio)) {
                throw new EscalaRegras.EscalaInvalidaException("O colaborador já tem escala iniciando em "
                        + l.cab().inicio() + ". Escolha uma data de início posterior.");
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE escala_clt SET vigencia_fim = ? WHERE id_escala = ?")) {
                ps.setDate(1, Date.valueOf(inicio.minusDays(1)));
                ps.setInt(2, l.idEscala());
                ps.executeUpdate();
            }
        }
    }

    private void inserirCabecalho(Connection c, int idpessoa, String modo, Integer f1, Integer f2,
                                  String turma, LocalDate inicio, Integer criadoPor) throws SQLException {
        String sql = "INSERT INTO escala_clt (idpessoa, modo, folga1, folga2, turma, vigencia_inicio, criado_por) "
                   + "VALUES (?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, idpessoa);
            ps.setString(2, modo);
            if (f1 != null) ps.setInt(3, f1); else ps.setNull(3, Types.SMALLINT);
            if (f2 != null) ps.setInt(4, f2); else ps.setNull(4, Types.SMALLINT);
            ps.setString(5, turma != null && !turma.isBlank() ? turma.trim() : null);
            ps.setDate(6, Date.valueOf(inicio));
            if (criadoPor != null) ps.setInt(7, criadoPor); else ps.setNull(7, Types.INTEGER);
            ps.executeUpdate();
        }
    }

    /** Cria escala FIXA (2 folgas já validadas pelas regras). */
    public void criarFixa(int idpessoa, List<Integer> folgas, String turma, LocalDate inicio, Integer criadoPor) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            TransacaoUtil.executar(c, cx -> {
                encerrarVigente(cx, idpessoa, inicio);
                try (PreparedStatement ps = cx.prepareStatement(
                        "DELETE FROM escala_clt_dia WHERE idpessoa = ? AND data >= ? AND origem = 'GERADA'")) {
                    ps.setInt(1, idpessoa);
                    ps.setDate(2, Date.valueOf(inicio));
                    ps.executeUpdate();
                }
                inserirCabecalho(cx, idpessoa, "FIXA", folgas.get(0), folgas.get(1), turma, inicio, criadoPor);
            });
        }
    }

    /** Grava um revezamento gerado: cabeçalho ROTATIVA (se preciso) + dias, substituindo o intervalo. */
    public void salvarRevezamento(Map<Integer, ? extends SortedMap<LocalDate, Boolean>> gerado, String turma,
                                  Integer criadoPor) throws SQLException {
        try (Connection c = new PostgresConnection().getConnection()) {
            TransacaoUtil.executar(c, cx -> {
                for (Map.Entry<Integer, ? extends SortedMap<LocalDate, Boolean>> e : gerado.entrySet()) {
                    int p = e.getKey();
                    SortedMap<LocalDate, Boolean> m = e.getValue();
                    LocalDate ini = m.firstKey(), fim = m.lastKey();
                    List<Linha> cabs = cabecalhos(cx, p, ini, ini);
                    boolean reaproveita = cabs.size() == 1 && "ROTATIVA".equals(cabs.get(0).cab().modo())
                            && Objects.equals(cabs.get(0).cab().turma(), turma != null && !turma.isBlank() ? turma.trim() : null)
                            && cabs.get(0).cab().fim() == null;
                    if (!reaproveita) {
                        encerrarVigente(cx, p, ini);
                        inserirCabecalho(cx, p, "ROTATIVA", null, null, turma, ini, criadoPor);
                    }
                    try (PreparedStatement del = cx.prepareStatement(
                            "DELETE FROM escala_clt_dia WHERE idpessoa = ? AND data BETWEEN ? AND ?");
                         PreparedStatement ins = cx.prepareStatement(
                            "INSERT INTO escala_clt_dia (idpessoa, data, tipo, turma, origem) VALUES (?,?,?,?,'GERADA')")) {
                        del.setInt(1, p); del.setDate(2, Date.valueOf(ini)); del.setDate(3, Date.valueOf(fim));
                        del.executeUpdate();
                        for (Map.Entry<LocalDate, Boolean> d : m.entrySet()) {
                            ins.setInt(1, p);
                            ins.setDate(2, Date.valueOf(d.getKey()));
                            ins.setString(3, d.getValue() ? "FOLGA" : "TRABALHO");
                            ins.setString(4, turma != null && !turma.isBlank() ? turma.trim() : null);
                            ins.addBatch();
                        }
                        ins.executeBatch();
                    }
                }
            });
        }
    }

    /**
     * Ajuste manual de dias (várias datas de uma vez). Valida a escala resultante nas semanas atingidas:
     * ≥ 2 folgas por semana completa e no máximo {@code maxDias} dias seguidos. Recusa com EscalaInvalidaException.
     */
    public void salvarDias(int idpessoa, Map<LocalDate, String> novos, int maxDias, Integer criadoPor) throws SQLException {
        if (novos.isEmpty()) throw new EscalaRegras.EscalaInvalidaException("Nenhum dia informado.");
        LocalDate min = Collections.min(novos.keySet()), max = Collections.max(novos.keySet());
        LocalDate de = EscalaRegras.segundaDe(min).minusDays(7), ate = max.plusDays(14);
        try (Connection c = new PostgresConnection().getConnection()) {
            List<Linha> cabs = cabecalhos(c, idpessoa, de, ate);
            Map<LocalDate, String> ov = new HashMap<>(dias(c, idpessoa, de, ate).getOrDefault(idpessoa, Map.of()));
            for (LocalDate d : novos.keySet()) {
                if (resolver(cabs, ov, d) == null)
                    throw new EscalaInvalidaMsg("O dia " + d + " não está coberto por uma escala do colaborador.");
            }
            ov.putAll(novos);
            SortedMap<LocalDate, Boolean> ef = new TreeMap<>();
            for (LocalDate d = de; !d.isAfter(ate); d = d.plusDays(1)) {
                Boolean f = resolver(cabs, ov, d);
                if (f != null) ef.put(d, f);
            }
            // só as semanas atingidas (e vizinhas, para a corrida) entram na checagem
            List<String> pr = new ArrayList<>();
            LocalDate segMin = EscalaRegras.segundaDe(min), domMax = EscalaRegras.segundaDe(max).plusDays(6);
            SortedMap<LocalDate, Boolean> alvo = new TreeMap<>(ef.subMap(segMin.minusDays(7), domMax.plusDays(8)));
            for (String s : EscalaRegras.problemas(alvo, maxDias)) pr.add(s);
            if (!pr.isEmpty()) throw new EscalaInvalidaMsg(String.join(" ", pr));
            TransacaoUtil.executar(c, cx -> {
                String sql = "INSERT INTO escala_clt_dia (idpessoa, data, tipo, origem) VALUES (?,?,?,'MANUAL') "
                           + "ON CONFLICT (idpessoa, data) DO UPDATE SET tipo = EXCLUDED.tipo, origem = 'MANUAL'";
                try (PreparedStatement ps = cx.prepareStatement(sql)) {
                    for (Map.Entry<LocalDate, String> e : novos.entrySet()) {
                        ps.setInt(1, idpessoa);
                        ps.setDate(2, Date.valueOf(e.getKey()));
                        ps.setString(3, e.getValue());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            });
        }
    }

    /** Alias interno para mensagens de recusa (herda a exceção das regras → HTTP 400). */
    private static final class EscalaInvalidaMsg extends EscalaRegras.EscalaInvalidaException {
        EscalaInvalidaMsg(String m) { super(m); }
    }
}
