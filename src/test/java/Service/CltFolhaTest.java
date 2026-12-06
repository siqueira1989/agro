package Service;

import Model.Model.ParametroJornada;
import Model.Model.PontoEletronico;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** V41 — chaves de cálculo do CLT (domingo × escala, divisor por dia, validações sem escala, hora extra do perfil). */
class CltFolhaTest {

    private static final List<ParametroJornada> V = List.of(
            new ParametroJornada(LocalDate.of(2000, 1, 1), new BigDecimal("44"), new BigDecimal("220"), 5, 3, ""),
            new ParametroJornada(LocalDate.of(2026, 12, 15), new BigDecimal("42"), new BigDecimal("210"), 5, 3, ""),
            new ParametroJornada(LocalDate.of(2027, 12, 15), new BigDecimal("40"), new BigDecimal("200"), 5, 3, ""));
    private static final BigDecimal SAL = new BigDecimal("2200.00");
    private static final BigDecimal UM_E_MEIO = new BigDecimal("1.50");

    private static final Function<LocalDate, BigDecimal> VH = d ->
            ParametrosFolhaService.valorHoraFolhaComDivisor(SAL, 8, JornadaVigente.em(V, d).divisorMensal());

    private static BigDecimal legado(int minutos, LocalDate refUnica, BigDecimal fator) {
        // fórmula antiga: horas totais × valor da hora de UM divisor × fator, arredondado no fim
        BigDecimal horas = BigDecimal.valueOf(minutos).divide(BigDecimal.valueOf(60), 4, RoundingMode.HALF_UP);
        return horas.multiply(VH.apply(refUnica)).multiply(fator).setScale(2, RoundingMode.HALF_UP);
    }

    // ───────────── 1) domingo × escala ─────────────

    @Test void domingoDeTrabalhoDaEscalaNaoPaga100() {
        assertFalse(RegrasFolhaClt.domingoPagaCem(true, false, Boolean.FALSE, "ESCALA"));   // domingo normal da escala
        assertTrue(RegrasFolhaClt.domingoPagaCem(true, false, Boolean.TRUE, "ESCALA"));     // domingo em FOLGA: 100%
        assertTrue(RegrasFolhaClt.domingoPagaCem(true, true, Boolean.TRUE, "ESCALA"));      // mesmo com folga na semana
        assertFalse(RegrasFolhaClt.domingoPagaCem(false, false, Boolean.TRUE, "ESCALA"));   // outro dia da semana
    }

    @Test void semEscalaMantemARegraAnterior() {
        assertTrue(RegrasFolhaClt.domingoPagaCem(true, false, null, "ESCALA"));    // sem escala, sem folga na semana: 100%
        assertFalse(RegrasFolhaClt.domingoPagaCem(true, true, null, "ESCALA"));    // sem escala, com folga compensatória
    }

    @Test void chaveLegadoVoltaAoComportamentoAnterior() {
        assertTrue(RegrasFolhaClt.domingoPagaCem(true, false, Boolean.FALSE, "LEGADO"));  // ignora a escala
        assertFalse(RegrasFolhaClt.domingoPagaCem(true, true, Boolean.TRUE, "LEGADO"));
    }

    @Test void exemploDaFichaDomingoNormalNaoPagaMais167() {
        // antes (LEGADO): 8 h × (2200/210 = 10,4762) × 2 = 167,62
        Map<LocalDate, Integer> dom = Map.of(LocalDate.of(2026, 12, 20), 480);
        assertEquals(new BigDecimal("167.62"), RegrasFolhaClt.somaPorHora(dom, VH, new BigDecimal("2.00")).setScale(2, RoundingMode.HALF_UP));
        // depois (ESCALA, domingo de trabalho): não vai para os 100%; o dia de 8 h não tem excedente → extra 0,00
        boolean cem = RegrasFolhaClt.domingoPagaCem(true, false, Boolean.FALSE, "ESCALA");
        BigDecimal extra100 = cem ? RegrasFolhaClt.somaPorHora(dom, VH, new BigDecimal("2.00")) : BigDecimal.ZERO;
        assertEquals(0, extra100.signum());
    }

    // ───────────── 2) divisor por dia ─────────────

    @Test void proRataDezembro2026ConferidoAMao() {
        // extra de 1 h em 10/12 (220 → 10,0000) e 1 h em 20/12 (210 → 10,4762): 15,00 + 15,7143 = 30,7143 → 30,71
        Map<LocalDate, Integer> m = new HashMap<>();
        m.put(RegrasFolhaClt.dataRefDivisor("DIA", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 31)), 60);
        m.put(RegrasFolhaClt.dataRefDivisor("DIA", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 31)), 60);
        assertEquals(new BigDecimal("30.71"), RegrasFolhaClt.somaPorHora(m, VH, UM_E_MEIO).setScale(2, RoundingMode.HALF_UP));
        // FIM_MES: tudo a 210 → 2 h × 10,4762 × 1,5 = 31,4286 → 31,43
        Map<LocalDate, Integer> fim = new HashMap<>();
        fim.merge(RegrasFolhaClt.dataRefDivisor("FIM_MES", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 31)), 60, Integer::sum);
        fim.merge(RegrasFolhaClt.dataRefDivisor("FIM_MES", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 31)), 60, Integer::sum);
        assertEquals(new BigDecimal("31.43"), RegrasFolhaClt.somaPorHora(fim, VH, UM_E_MEIO).setScale(2, RoundingMode.HALF_UP));
    }

    @Test void proRataDezembro2027ENoturno() {
        // 10/12/2027 (210 → 10,4762) e 20/12/2027 (200 → 11,0000): 15,7143 + 16,5000 = 32,2143 → 32,21
        Map<LocalDate, Integer> m = Map.of(LocalDate.of(2027, 12, 10), 60, LocalDate.of(2027, 12, 20), 60);
        assertEquals(new BigDecimal("32.21"), RegrasFolhaClt.somaPorHora(m, VH, UM_E_MEIO).setScale(2, RoundingMode.HALF_UP));
        // adicional noturno 25%: 2 h em 10/12/2026 (10,0000) + 2 h em 20/12/2026 (10,4762) = 5,00 + 5,2381 = 10,2381 → 10,24
        Map<LocalDate, Integer> n = Map.of(LocalDate.of(2026, 12, 10), 120, LocalDate.of(2026, 12, 20), 120);
        assertEquals(new BigDecimal("10.24"), RegrasFolhaClt.somaPorHora(n, VH, new BigDecimal("0.25")).setScale(2, RoundingMode.HALF_UP));
    }

    @Test void periodoAntesDe15Dezembro2026ficaIdenticoAoAtual() {
        // novembro/2026 inteiro: vários dias, minutos quebrados; DIA, FIM_MES e fórmula antiga dão o MESMO valor
        int[] dias = {2, 3, 4, 9, 10, 11, 16, 17, 18, 23, 24, 25, 30};
        int[] mins = {37, 95, 11, 59, 61, 7, 120, 45, 33, 13, 88, 5, 17};
        Map<LocalDate, Integer> dia = new HashMap<>(), fim = new HashMap<>();
        int total = 0;
        for (int i = 0; i < dias.length; i++) {
            LocalDate d = LocalDate.of(2026, 11, dias[i]);
            dia.merge(RegrasFolhaClt.dataRefDivisor("DIA", d, LocalDate.of(2026, 11, 30)), mins[i], Integer::sum);
            fim.merge(RegrasFolhaClt.dataRefDivisor("FIM_MES", d, LocalDate.of(2026, 11, 30)), mins[i], Integer::sum);
            total += mins[i];
        }
        BigDecimal antigo = legado(total, LocalDate.of(2026, 11, 30), UM_E_MEIO);
        assertEquals(antigo, RegrasFolhaClt.somaPorHora(dia, VH, UM_E_MEIO).setScale(2, RoundingMode.HALF_UP));
        assertEquals(antigo, RegrasFolhaClt.somaPorHora(fim, VH, UM_E_MEIO).setScale(2, RoundingMode.HALF_UP));
        // até 14/12/2026 também (divisor 220)
        Map<LocalDate, Integer> ate14 = Map.of(LocalDate.of(2026, 12, 1), 47, LocalDate.of(2026, 12, 14), 83);
        assertEquals(legado(130, LocalDate.of(2026, 12, 14), UM_E_MEIO),
                RegrasFolhaClt.somaPorHora(ate14, VH, UM_E_MEIO).setScale(2, RoundingMode.HALF_UP));
    }

    @Test void mesSemViradaDeVigenciaIgualAoCalculoAtual() {
        // janeiro/2027 (tudo em 210): por dia == um divisor só
        Map<LocalDate, Integer> m = new HashMap<>();
        int total = 0;
        for (int d = 4; d <= 29; d += 5) { m.put(LocalDate.of(2027, 1, d), 41 + d); total += 41 + d; }
        assertEquals(legado(total, LocalDate.of(2027, 1, 31), new BigDecimal("2.00")),
                RegrasFolhaClt.somaPorHora(m, VH, new BigDecimal("2.00")).setScale(2, RoundingMode.HALF_UP));
    }

    @Test void horaExtraCadastradaNaoUsaDivisor() {
        Map<LocalDate, Integer> m = Map.of(LocalDate.of(2026, 12, 10), 60, LocalDate.of(2026, 12, 20), 90);
        BigDecimal vhe = new BigDecimal("18.00");
        assertEquals(new BigDecimal("45.00"), RegrasFolhaClt.somaPorHora(m, d -> vhe, BigDecimal.ONE).setScale(2, RoundingMode.HALF_UP));
    }

    // ───────────── 3) validações sem escala ─────────────

    @Test void semEscalaRecebeTetoIntraEInterMasNaoConsecutivos() {
        LocalDate seg = LocalDate.of(2026, 12, 21);
        ParametroJornada p42 = JornadaVigente.em(V, seg);
        List<PontoEletronico> viz = new ArrayList<>();
        for (int i = 0; i < 5; i++) viz.add(dia(seg.plusDays(i), "07:00", "12:00", "12:30", "17:00"));   // 9h30/dia, intervalo 30 min
        PontoEletronico sexto = dia(seg.plusDays(5), "07:00", "12:00", "13:00", "16:00");
        List<String> cods = new ArrayList<>();
        PontoRegras.avaliar(sexto, viz, p42, false).forEach(a -> cods.add(a.codigo()));
        assertTrue(cods.contains("TETO_SEMANAL"));
        assertFalse(cods.contains("CONSECUTIVOS"));            // só para quem tem escala
        PontoEletronico intra = dia(seg.plusDays(7), "07:00", "12:00", "12:30", "16:30");
        assertTrue(PontoRegras.avaliar(intra, List.of(), p42, false).stream().anyMatch(a -> a.codigo().equals("INTRAJORNADA")));
        PontoEletronico noite = dia(seg.plusDays(8), "14:00", "18:00", "19:00", "23:00");
        PontoEletronico manha = dia(seg.plusDays(9), "06:00", "10:00", "11:00", "14:00");
        assertTrue(PontoRegras.avaliar(manha, List.of(noite), p42, false).stream().anyMatch(a -> a.codigo().equals("INTERJORNADA")));
        // com escala o 6º dia continua alertando
        assertTrue(PontoRegras.avaliar(sexto, viz, p42, true).stream().anyMatch(a -> a.codigo().equals("CONSECUTIVOS")));
    }

    // ───────────── 4) hora extra do perfil ─────────────

    @Test void horaExtraDoPerfilSegueODivisorDaVigencia() {
        // antes: 2200 ÷ (8 × 22 dias úteis) × 1,5 = 18,75; agora 2200 ÷ 210 × 1,5 = 15,71 (dez/2026) e 220 → 15,00 (nov/2026)
        assertEquals(new BigDecimal("15.71"), RegrasFolhaClt.horaExtraPerfil(SAL, 8, BigDecimal.ZERO, JornadaVigente.em(V, LocalDate.of(2026, 12, 31)).divisorMensal()));
        assertEquals(new BigDecimal("15.00"), RegrasFolhaClt.horaExtraPerfil(SAL, 8, null, JornadaVigente.em(V, LocalDate.of(2026, 11, 30)).divisorMensal()));
        assertEquals(new BigDecimal("16.50"), RegrasFolhaClt.horaExtraPerfil(SAL, 8, null, JornadaVigente.em(V, LocalDate.of(2027, 12, 31)).divisorMensal()));
        assertEquals(new BigDecimal("20.00"), RegrasFolhaClt.horaExtraPerfil(SAL, 8, new BigDecimal("20.00"), new BigDecimal("210")));   // cadastrada vence
        assertEquals(BigDecimal.ZERO, RegrasFolhaClt.horaExtraPerfil(BigDecimal.ZERO, 8, null, new BigDecimal("210")));
    }

    private static PontoEletronico dia(LocalDate d, String e1, String s1, String e2, String s2) {
        PontoEletronico p = new PontoEletronico();
        p.setIdFuncionario(1); p.setDataRegistro(d);
        p.setEntrada1(LocalTime.parse(e1)); p.setSaida1(LocalTime.parse(s1));
        p.setEntrada2(LocalTime.parse(e2)); p.setSaida2(LocalTime.parse(s2));
        CalculoPontoRural.calcular(p, null, 480);
        return p;
    }
}
