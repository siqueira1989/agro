package Service;

import Model.Model.ParametroJornada;
import Model.Model.PontoEletronico;
import Service.EscalaRegras.Cabecalho;
import Service.PontoRegras.Aviso;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Testes puros (sem banco) do módulo CLT — escala 5x2, jornada por vigência e validações de ponto. */
class CltEscalaTest {

    private static final List<ParametroJornada> VIGENCIAS = List.of(
            new ParametroJornada(LocalDate.of(2000, 1, 1), new BigDecimal("44"), new BigDecimal("220"), 5, 3, "44h"),
            new ParametroJornada(LocalDate.of(2026, 12, 15), new BigDecimal("42"), new BigDecimal("210"), 5, 3, "42h"),
            new ParametroJornada(LocalDate.of(2027, 12, 15), new BigDecimal("40"), new BigDecimal("200"), 5, 3, "40h"));

    private static ParametroJornada par(LocalDate d) { return JornadaVigente.em(VIGENCIAS, d); }

    // ───────────── 5x2 obrigatório ─────────────

    @Test void recusa6x1PorPadraoEPorUmaFolga() {
        var e1 = assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa("6x1", List.of(7)));
        assertTrue(e1.getMessage().contains("6x1"));
        var e2 = assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa(null, List.of(7)));
        assertTrue(e2.getMessage().contains("6x1"));
    }

    @Test void exigeExatamenteDuasFolgasDistintas() {
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa(null, null));
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa(null, List.of()));
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa(null, List.of(1, 2, 3)));
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa(null, List.of(3, 3)));
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () -> EscalaRegras.validarFolgasFixa(null, List.of(0, 3)));
        assertEquals(List.of(6, 7), EscalaRegras.validarFolgasFixa("5x2", List.of(7, 6)));
        assertEquals(List.of(2, 3), EscalaRegras.validarFolgasFixa(" 5X2 ", List.of(2, 3)));   // qualquer par de dias
        assertEquals(List.of(1, 7), EscalaRegras.validarFolgasFixa(null, List.of(7, 1)));      // dom+seg
    }

    @Test void fixaSemDomingoGeraAlerta() {
        assertNull(EscalaRegras.alertaFixaSemDomingo(List.of(6, 7)));
        assertNotNull(EscalaRegras.alertaFixaSemDomingo(List.of(2, 3)));
    }

    @Test void diaDaEscalaFixaEOverride() {
        Cabecalho h = new Cabecalho("FIXA", 6, 7, LocalDate.of(2026, 12, 1), null, null);
        assertEquals(Boolean.TRUE, EscalaRegras.folgaNoDia(h, Map.of(), LocalDate.of(2026, 12, 12)));   // sábado
        assertEquals(Boolean.TRUE, EscalaRegras.folgaNoDia(h, Map.of(), LocalDate.of(2026, 12, 13)));   // domingo
        assertEquals(Boolean.FALSE, EscalaRegras.folgaNoDia(h, Map.of(), LocalDate.of(2026, 12, 14)));  // segunda
        assertNull(EscalaRegras.folgaNoDia(h, Map.of(), LocalDate.of(2026, 11, 30)));                   // antes da vigência
        assertEquals(Boolean.FALSE, EscalaRegras.folgaNoDia(h, Map.of(LocalDate.of(2026, 12, 12), "TRABALHO"), LocalDate.of(2026, 12, 12)));
    }

    // ───────────── teto por data (44/42/40) ─────────────

    @Test void tetoEDivisorPorDataNasBordas() {
        assertEquals(0, new BigDecimal("44").compareTo(par(LocalDate.of(2026, 12, 14)).horasSemanais()));
        assertEquals(0, new BigDecimal("220").compareTo(par(LocalDate.of(2026, 12, 14)).divisorMensal()));
        assertEquals(0, new BigDecimal("42").compareTo(par(LocalDate.of(2026, 12, 15)).horasSemanais()));
        assertEquals(0, new BigDecimal("210").compareTo(par(LocalDate.of(2026, 12, 15)).divisorMensal()));
        assertEquals(0, new BigDecimal("42").compareTo(par(LocalDate.of(2027, 12, 14)).horasSemanais()));
        assertEquals(0, new BigDecimal("40").compareTo(par(LocalDate.of(2027, 12, 15)).horasSemanais()));
        assertEquals(0, new BigDecimal("200").compareTo(par(LocalDate.of(2027, 12, 15)).divisorMensal()));
        assertEquals(44 * 60, par(LocalDate.of(1990, 1, 1)).tetoSemanalMin());   // sem vigência: padrão 44 h
    }

    @Test void tetoSemanalAlertaConformeVigencia() {
        // 5 dias de 8h45 = 43h45 → acima de 42 h, abaixo de 44 h
        LocalDate seg44 = LocalDate.of(2026, 12, 7), seg42 = LocalDate.of(2026, 12, 21);
        for (LocalDate seg : List.of(seg44, seg42)) {
            List<PontoEletronico> v = new ArrayList<>();
            for (int i = 0; i < 4; i++) v.add(dia(seg.plusDays(i), "07:00", "12:00", "13:00", "16:45"));
            PontoEletronico novo = dia(seg.plusDays(4), "07:00", "12:00", "13:00", "16:45");
            boolean alerta = temCodigo(PontoRegras.avaliar(novo, v, par(novo.getDataRegistro())), "TETO_SEMANAL");
            assertEquals(seg == seg42, alerta, "semana " + seg);
        }
        // 40 h a partir de 15/12/2027: 5 x 8h = 40h não alerta; 8h15 no último dia alerta
        LocalDate seg = LocalDate.of(2027, 12, 20);
        List<PontoEletronico> v = new ArrayList<>();
        for (int i = 0; i < 4; i++) v.add(dia(seg.plusDays(i), "07:00", "12:00", "13:00", "16:00"));
        assertFalse(temCodigo(PontoRegras.avaliar(dia(seg.plusDays(4), "07:00", "12:00", "13:00", "16:00"), v, par(seg)), "TETO_SEMANAL"));
        assertTrue(temCodigo(PontoRegras.avaliar(dia(seg.plusDays(4), "07:00", "12:00", "13:00", "16:15"), v, par(seg)), "TETO_SEMANAL"));
    }

    // ───────────── 6º dia consecutivo ─────────────

    @Test void sextoDiaConsecutivoAlerta() {
        LocalDate seg = LocalDate.of(2026, 12, 7);
        List<PontoEletronico> v = new ArrayList<>();
        for (int i = 0; i < 4; i++) v.add(dia(seg.plusDays(i), "07:00", "11:00", "12:00", "15:00"));
        assertFalse(temCodigo(PontoRegras.avaliar(dia(seg.plusDays(4), "07:00", "11:00", "12:00", "15:00"), v, par(seg)), "CONSECUTIVOS"));  // 5º
        v.add(dia(seg.plusDays(4), "07:00", "11:00", "12:00", "15:00"));
        assertTrue(temCodigo(PontoRegras.avaliar(dia(seg.plusDays(5), "07:00", "11:00", "12:00", "15:00"), v, par(seg)), "CONSECUTIVOS"));   // 6º
    }

    // ───────────── intra / interjornada ─────────────

    @Test void intrajornadaMinimaDeUmaHora() {
        LocalDate d = LocalDate.of(2026, 12, 8);
        assertTrue(temCodigo(PontoRegras.avaliar(dia(d, "07:00", "12:00", "12:30", "16:30"), List.of(), par(d)), "INTRAJORNADA"));   // 30 min
        assertFalse(temCodigo(PontoRegras.avaliar(dia(d, "07:00", "12:00", "13:00", "17:00"), List.of(), par(d)), "INTRAJORNADA"));  // 1 h
        assertTrue(temCodigo(PontoRegras.avaliar(dia(d, "07:00", "14:30", null, null), List.of(), par(d)), "INTRAJORNADA"));         // 7h30 sem intervalo
        assertFalse(temCodigo(PontoRegras.avaliar(dia(d, "07:00", "13:00", null, null), List.of(), par(d)), "INTRAJORNADA"));        // 6h: não exige
        assertFalse(temCodigo(PontoRegras.avaliar(dia(d, "07:00", null, null, null), List.of(), par(d)), "INTRAJORNADA"));           // dia ainda aberto
    }

    @Test void interjornadaMinimaDeOnzeHoras() {
        LocalDate d = LocalDate.of(2026, 12, 8);
        PontoEletronico ontem = dia(d.minusDays(1), "13:00", "17:00", "18:00", "22:00");
        assertTrue(temCodigo(PontoRegras.avaliar(dia(d, "07:00", "11:00", "12:00", "15:00"), List.of(ontem), par(d)), "INTERJORNADA"));   // 9 h
        assertFalse(temCodigo(PontoRegras.avaliar(dia(d, "09:00", "13:00", "14:00", "18:00"), List.of(ontem), par(d)), "INTERJORNADA")); // 11 h
        // turno que vira a meia-noite: 14:00–02:00 (dia seguinte) e novo início às 12:00 = 10 h
        PontoEletronico noite = dia(d.minusDays(1), "14:00", "20:00", "20:30", "02:00");
        assertTrue(temCodigo(PontoRegras.avaliar(dia(d, "12:00", "16:00", null, null), List.of(noite), par(d)), "INTERJORNADA"));
        // verificação também contra o dia seguinte já lançado
        PontoEletronico amanha = dia(d.plusDays(1), "06:00", "10:00", "11:00", "14:00");
        assertTrue(temCodigo(PontoRegras.avaliar(dia(d, "14:00", "18:00", "19:00", "22:00"), List.of(amanha), par(d)), "INTERJORNADA"));
    }

    // ───────────── ponto em dia de folga ─────────────

    @Test void pontoEmFolgaExigeMotivo() {
        var b = assertThrows(PontoValidacaoService.Bloqueio.class, () -> PontoValidacaoService.exigirMotivo(null, null));
        assertEquals(400, b.status);
        assertTrue(b.requerMotivo);
        assertThrows(PontoValidacaoService.Bloqueio.class, () -> PontoValidacaoService.exigirMotivo("FERIAS", null));
        assertEquals("EXTRA", PontoValidacaoService.exigirMotivo("extra", null));
        assertEquals("PRODUCAO", PontoValidacaoService.exigirMotivo(null, "PRODUCAO"));   // já gravado no dia
    }

    // ───────────── revezamento ─────────────

    @Test void geradorRespeitaTodasAsRegras() {
        for (int n = 2; n <= 9; n++) {
            List<Integer> pessoas = new ArrayList<>();
            for (int i = 1; i <= n; i++) pessoas.add(100 + i);
            LocalDate ini = LocalDate.of(2026, 12, 9), fim = LocalDate.of(2027, 3, 3);   // não alinhado às semanas
            Map<Integer, SortedMap<LocalDate, Boolean>> g = EscalaRegras.gerarRevezamento(pessoas, ini, fim, 5, 3, 1, null);
            assertEquals(LocalDate.of(2026, 12, 7), g.values().iterator().next().firstKey());   // semanas completas
            Map<LocalDate, Integer> trabalham = new TreeMap<>();
            for (var e : g.entrySet()) {
                assertTrue(EscalaRegras.problemas(e.getValue(), 5).isEmpty(), "n=" + n + " " + EscalaRegras.problemas(e.getValue(), 5));
                assertTrue(EscalaRegras.maiorSequenciaTrabalho(e.getValue()) <= 5);
                assertTrue(EscalaRegras.maxDomingosTrabalhadosSeguidos(e.getValue()) < 3, "domingos n=" + n);
                Map<LocalDate, Long> folgasSemana = new HashMap<>();
                for (var d : e.getValue().entrySet()) {
                    if (d.getValue()) folgasSemana.merge(EscalaRegras.segundaDe(d.getKey()), 1L, Long::sum);
                    else trabalham.merge(d.getKey(), 1, Integer::sum);
                }
                folgasSemana.values().forEach(q -> assertEquals(2L, q));   // exatamente 2 folgas por semana
            }
            for (var e : g.values().iterator().next().keySet()) {
                assertTrue(trabalham.getOrDefault(e, 0) >= 1, "dia sem ninguém: " + e + " n=" + n);   // 7 dias cobertos
            }
        }
    }

    @Test void geradorContinuaDeUmaCorridaAnterior() {
        // quem chega com 5 dias seguidos precisa folgar já na segunda
        Map<Integer, SortedMap<LocalDate, Boolean>> g = EscalaRegras.gerarRevezamento(
                List.of(1, 2, 3), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 20), 5, 3, 1, Map.of(1, 5));
        assertTrue(g.get(1).get(LocalDate.of(2026, 12, 7)));
    }

    @Test void geradorRecusaTurmaPequenaOuCoberturaImpossivel() {
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () ->
                EscalaRegras.gerarRevezamento(List.of(1), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13), 5, 3, 1, null));
        assertThrows(EscalaRegras.EscalaInvalidaException.class, () ->
                EscalaRegras.gerarRevezamento(List.of(1, 2), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13), 5, 3, 2, null));
    }

    @Test void edicaoManualQueViolaERecusada() {
        // semana com 1 folga só (6x1) e 7 dias seguidos
        SortedMap<LocalDate, Boolean> m = new TreeMap<>();
        for (int i = 0; i < 14; i++) m.put(LocalDate.of(2026, 12, 7).plusDays(i), i == 6);
        assertFalse(EscalaRegras.problemas(m, 5).isEmpty());
    }

    // ───────────── divisor da hora por data ─────────────

    @Test void divisorDaHoraSegueAVigenciaSemAlterarPeriodoAntigo() {
        BigDecimal salario = new BigDecimal("2200.00");
        // período 2026-11 (último dia 30/11): vigência 44 h → 220 → R$ 10,00
        assertEquals(new BigDecimal("10.0000"), hora(salario, LocalDate.of(2026, 11, 30)));
        // o mesmo período recalculado "depois" continua com 220 (a data de referência é a do período, não a de hoje)
        assertEquals(new BigDecimal("10.0000"), hora(salario, LocalDate.of(2026, 11, 30)));
        // 14/12 → 220; 15/12 → 210; 2027-12-14 → 210; 2027-12-15 → 200
        assertEquals(new BigDecimal("10.0000"), hora(salario, LocalDate.of(2026, 12, 14)));
        assertEquals(new BigDecimal("10.4762"), hora(salario, LocalDate.of(2026, 12, 15)));
        assertEquals(new BigDecimal("10.4762"), hora(salario, LocalDate.of(2027, 12, 14)));
        assertEquals(new BigDecimal("11.0000"), hora(salario, LocalDate.of(2027, 12, 15)));
        // a versão antiga (2 argumentos) segue igual: 27,5 × 8 = 220
        assertEquals(new BigDecimal("10.0000"), ParametrosFolhaService.valorHoraFolha(salario, 8));
        // jornada diária de 6 h escala proporcional ao divisor
        assertEquals(ParametrosFolhaService.valorHoraFolhaComDivisor(salario, 6, new BigDecimal("210")),
                salario.divide(new BigDecimal("157.5"), 4, java.math.RoundingMode.HALF_UP));
    }

    // ───────────── helpers ─────────────

    private static BigDecimal hora(BigDecimal sal, LocalDate ref) {
        return ParametrosFolhaService.valorHoraFolhaComDivisor(sal, 8, par(ref).divisorMensal());
    }

    private static boolean temCodigo(List<Aviso> l, String cod) {
        return l.stream().anyMatch(a -> a.codigo().equals(cod));
    }

    private static PontoEletronico dia(LocalDate d, String e1, String s1, String e2, String s2) {
        PontoEletronico p = new PontoEletronico();
        p.setIdFuncionario(1);
        p.setDataRegistro(d);
        p.setEntrada1(t(e1)); p.setSaida1(t(s1)); p.setEntrada2(t(e2)); p.setSaida2(t(s2));
        CalculoPontoRural.calcular(p, null, 480);
        return p;
    }

    private static LocalTime t(String s) { return s == null ? null : LocalTime.parse(s); }
}
