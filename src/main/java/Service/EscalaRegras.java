package Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * Regras puras da escala 5x2 (EC 141/2026) — sem banco, testáveis em isolamento.
 * Semana = segunda a domingo (como o DSR do sistema). Dias da semana em ISO: 1=seg … 7=dom.
 */
public final class EscalaRegras {

    private EscalaRegras() { }

    /** Escala recusada pelas regras (vira HTTP 400 no controller). */
    public static class EscalaInvalidaException extends IllegalArgumentException {
        public EscalaInvalidaException(String m) { super(m); }
    }

    /** Cabeçalho de escala usado só para resolver o dia (espelho de escala_clt). */
    public record Cabecalho(String modo, Integer folga1, Integer folga2,
                            LocalDate inicio, LocalDate fim, String turma) {
        public boolean cobre(LocalDate d) {
            return !d.isBefore(inicio) && (fim == null || !d.isAfter(fim));
        }
    }

    // ───────────────────────── 5x2 obrigatório ─────────────────────────

    /**
     * Valida o regime e devolve os 2 dias de folga ordenados.
     * @param padrao texto opcional ("5x2"); qualquer outro padrão (ex.: "6x1") é recusado
     */
    public static List<Integer> validarFolgasFixa(String padrao, List<Integer> folgas) {
        if (padrao != null && !padrao.isBlank()
                && !padrao.trim().toLowerCase(Locale.ROOT).replace(" ", "").equals("5x2")) {
            throw new EscalaInvalidaException("Escala " + padrao.trim()
                    + " não é aceita: só o regime 5x2 (5 dias de trabalho e 2 de folga por semana).");
        }
        if (folgas == null || folgas.isEmpty()) {
            throw new EscalaInvalidaException("Escolha explicitamente os 2 dias de folga da semana (regime 5x2).");
        }
        if (folgas.size() == 1) {
            throw new EscalaInvalidaException("Escala 6x1 não é aceita: com 1 folga por semana o regime é 6x1. "
                    + "Informe 2 dias de folga por semana (5x2).");
        }
        if (folgas.size() > 2) {
            throw new EscalaInvalidaException("Regime 5x2: escolha exatamente 2 dias de folga por semana.");
        }
        int a = folgas.get(0), b = folgas.get(1);
        if (a < 1 || a > 7 || b < 1 || b > 7) {
            throw new EscalaInvalidaException("Dia de folga inválido (use 1=segunda … 7=domingo).");
        }
        if (a == b) {
            throw new EscalaInvalidaException("Os 2 dias de folga devem ser diferentes.");
        }
        return a < b ? List.of(a, b) : List.of(b, a);
    }

    /** Em escala FIXA, ao menos uma das folgas deve ser o domingo; senão devolve o alerta. */
    public static String alertaFixaSemDomingo(List<Integer> folgas) {
        return folgas.contains(7) ? null
                : "Nenhuma das folgas é o domingo — a folga dominical precisa ser validada pelo jurídico.";
    }

    // ───────────────────────── resolução do dia ─────────────────────────

    /**
     * Folga (true) ou trabalho (false) no dia; null se o cabeçalho não cobre a data.
     * Um ajuste dia a dia (override TRABALHO|FOLGA) vale mais que o padrão.
     */
    public static Boolean folgaNoDia(Cabecalho h, Map<LocalDate, String> overrides, LocalDate d) {
        if (h == null || !h.cobre(d)) return null;
        String o = overrides != null ? overrides.get(d) : null;
        if (o != null) return "FOLGA".equals(o);
        if ("FIXA".equals(h.modo())) {
            int dow = d.getDayOfWeek().getValue();
            return h.folga1() != null && h.folga2() != null && (dow == h.folga1() || dow == h.folga2());
        }
        return false;
    }

    public static LocalDate segundaDe(LocalDate d) {
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    // ───────────────────────── verificação de uma escala dia a dia ─────────────────────────

    /** Maior sequência de dias de trabalho (false = trabalho) em datas contíguas. */
    public static int maiorSequenciaTrabalho(SortedMap<LocalDate, Boolean> folga) {
        int max = 0, atual = 0;
        LocalDate ant = null;
        for (Map.Entry<LocalDate, Boolean> e : folga.entrySet()) {
            if (ant != null && !e.getKey().equals(ant.plusDays(1))) atual = 0;
            if (Boolean.TRUE.equals(e.getValue())) atual = 0;
            else { atual++; max = Math.max(max, atual); }
            ant = e.getKey();
        }
        return max;
    }

    /**
     * Problemas de uma escala: dias seguidos acima do limite e semanas COMPLETAS (seg–dom)
     * com menos de 2 folgas.
     */
    public static List<String> problemas(SortedMap<LocalDate, Boolean> folga, int maxDiasConsecutivos) {
        List<String> out = new ArrayList<>();
        int atual = 0;
        LocalDate ant = null, inicioRun = null;
        for (Map.Entry<LocalDate, Boolean> e : folga.entrySet()) {
            if (ant != null && !e.getKey().equals(ant.plusDays(1))) { atual = 0; inicioRun = null; }
            if (Boolean.TRUE.equals(e.getValue())) { atual = 0; inicioRun = null; }
            else {
                if (atual == 0) inicioRun = e.getKey();
                atual++;
                if (atual == maxDiasConsecutivos + 1) {
                    out.add("Mais de " + maxDiasConsecutivos + " dias seguidos de trabalho a partir de " + inicioRun + ".");
                }
            }
            ant = e.getKey();
        }
        Map<LocalDate, List<Boolean>> semanas = new TreeMap<>();
        for (Map.Entry<LocalDate, Boolean> e : folga.entrySet()) {
            semanas.computeIfAbsent(segundaDe(e.getKey()), k -> new ArrayList<>()).add(e.getValue());
        }
        for (Map.Entry<LocalDate, List<Boolean>> s : semanas.entrySet()) {
            if (s.getValue().size() < 7) continue;
            long folgas = s.getValue().stream().filter(Boolean.TRUE::equals).count();
            if (folgas < 2) out.add("Semana de " + s.getKey() + " com " + folgas + " folga(s): são obrigatórias 2 por semana (5x2).");
        }
        return out;
    }

    /** Maior sequência de domingos TRABALHADOS em semanas seguidas (para o alerta de folga dominical). */
    public static int maxDomingosTrabalhadosSeguidos(SortedMap<LocalDate, Boolean> folga) {
        int max = 0, atual = 0;
        LocalDate ant = null;
        for (Map.Entry<LocalDate, Boolean> e : folga.entrySet()) {
            if (e.getKey().getDayOfWeek() != DayOfWeek.SUNDAY) continue;
            if (ant != null && !e.getKey().equals(ant.plusWeeks(1))) atual = 0;
            if (Boolean.TRUE.equals(e.getValue())) atual = 0;
            else { atual++; max = Math.max(max, atual); }
            ant = e.getKey();
        }
        return max;
    }

    // ───────────────────────── gerador de revezamento ─────────────────────────

    /**
     * Distribui 2 folgas por semana para cada pessoa da turma, de modo que a fazenda opere nos 7 dias.
     *
     * <ul>
     *   <li>Semanas completas seg–dom: {@code inicio} sobe para a segunda e {@code fim} para o domingo.</li>
     *   <li>Ninguém trabalha mais de {@code maxDiasConsecutivos} dias seguidos (inclusive na virada de semana).</li>
     *   <li>Cada um com exatamente 2 folgas por semana.</li>
     *   <li>Domingo: ao menos 1 folga a cada {@code domingoACadaSemanas} domingos.</li>
     *   <li>Cada dia com ao menos {@code minPorDia} pessoas trabalhando; senão lança erro.</li>
     * </ul>
     *
     * @param corridaInicial dias de trabalho seguidos imediatamente antes do início (padrão 0)
     * @return pessoa → (data → true se FOLGA)
     */
    public static Map<Integer, SortedMap<LocalDate, Boolean>> gerarRevezamento(
            List<Integer> pessoas, LocalDate inicio, LocalDate fim,
            int maxDiasConsecutivos, int domingoACadaSemanas, int minPorDia,
            Map<Integer, Integer> corridaInicial) {

        if (pessoas == null || new HashSet<>(pessoas).size() < 2) {
            throw new EscalaInvalidaException("O revezamento exige ao menos 2 colaboradores para a fazenda operar nos 7 dias.");
        }
        if (inicio == null || fim == null || fim.isBefore(inicio)) {
            throw new EscalaInvalidaException("Período inválido.");
        }
        if (maxDiasConsecutivos < 1) maxDiasConsecutivos = 5;
        if (domingoACadaSemanas < 1) domingoACadaSemanas = 3;
        if (minPorDia < 1) minPorDia = 1;

        LocalDate seg = segundaDe(inicio);
        LocalDate dom = fim.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        int semanas = (int) (java.time.temporal.ChronoUnit.DAYS.between(seg, dom) + 1) / 7;
        if (semanas > 53) throw new EscalaInvalidaException("Período máximo de 53 semanas por geração.");

        List<int[]> pares = new ArrayList<>();
        for (int a = 0; a < 7; a++) for (int b = a + 1; b < 7; b++) pares.add(new int[]{a, b});

        Busca busca = new Busca(pessoas.size(), semanas, pares, maxDiasConsecutivos, domingoACadaSemanas, minPorDia);
        for (int i = 0; i < busca.n; i++) {
            Integer c = corridaInicial != null ? corridaInicial.get(pessoas.get(i)) : null;
            busca.corrida[i] = c != null ? Math.min(c, maxDiasConsecutivos) : 0;
            busca.domSeguidos[i] = i % domingoACadaSemanas;   // escalonado: evita todos forçados no mesmo domingo
        }
        if (!busca.resolver(0)) {
            throw new EscalaInvalidaException("Não foi possível montar folgas 5x2 com " + busca.n + " colaborador(es) mantendo pelo menos "
                    + minPorDia + " pessoa(s) trabalhando em todos os 7 dias e no máximo " + maxDiasConsecutivos
                    + " dias seguidos. Inclua mais colaboradores na turma.");
        }

        Map<Integer, SortedMap<LocalDate, Boolean>> out = new LinkedHashMap<>();
        for (Integer p : pessoas) out.put(p, new TreeMap<>());
        for (int w = 0; w < semanas; w++) {
            LocalDate segunda = seg.plusWeeks(w);
            for (int i = 0; i < busca.n; i++) {
                int[] par = pares.get(busca.escolha[w][i]);
                SortedMap<LocalDate, Boolean> m = out.get(pessoas.get(i));
                for (int d = 0; d < 7; d++) m.put(segunda.plusDays(d), d == par[0] || d == par[1]);
            }
        }
        return out;
    }

    /** Busca com retrocesso (semana a semana, pessoa a pessoa) — garante as regras ou conclui que são impossíveis. */
    private static final class Busca {
        final int n, semanas, max, domN, minPorDia;
        final List<int[]> pares;
        final int[] corrida, domSeguidos, ultimoPar;
        final int[][] escolha;
        final int[] folgasNoDia = new int[7];
        long nos = 0;

        Busca(int n, int semanas, List<int[]> pares, int max, int domN, int minPorDia) {
            this.n = n; this.semanas = semanas; this.pares = pares; this.max = max; this.domN = domN; this.minPorDia = minPorDia;
            corrida = new int[n]; domSeguidos = new int[n]; ultimoPar = new int[n];
            Arrays.fill(ultimoPar, -1);
            escolha = new int[semanas][n];
        }

        boolean resolver(int pos) {
            if (pos == semanas * n) return true;
            if (++nos > 3_000_000L) return false;
            int w = pos / n, k = pos % n, i = (k + w) % n;
            if (k == 0) Arrays.fill(folgasNoDia, 0);
            boolean forcaDomingo = domSeguidos[i] >= domN - 1;
            List<long[]> cand = new ArrayList<>();
            for (int q = 0; q < pares.size(); q++) {
                int idx = (q + w + i) % pares.size();   // desempate rotativo
                int[] par = pares.get(idx);
                if (corrida[i] + par[0] > max) continue;
                if (forcaDomingo && par[1] != 6) continue;
                if (n - folgasNoDia[par[0]] - 1 < minPorDia || n - folgasNoDia[par[1]] - 1 < minPorDia) continue;
                long custo = (long) (folgasNoDia[par[0]] + folgasNoDia[par[1]]) * 100 + (idx == ultimoPar[i] ? 10 : 0);
                cand.add(new long[]{custo, q, idx});
            }
            cand.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
            int corridaAnt = corrida[i], domAnt = domSeguidos[i], parAnt = ultimoPar[i];
            for (long[] c : cand) {
                int idx = (int) c[2];
                int[] par = pares.get(idx);
                folgasNoDia[par[0]]++; folgasNoDia[par[1]]++;
                escolha[w][i] = idx; ultimoPar[i] = idx;
                corrida[i] = 6 - par[1];
                domSeguidos[i] = par[1] == 6 ? 0 : domAnt + 1;
                // ao fim da semana, o estado de folgasNoDia é recalculado no início da próxima
                int[] salvo = folgasNoDia.clone();
                if (resolver(pos + 1)) return true;
                System.arraycopy(salvo, 0, folgasNoDia, 0, 7);
                folgasNoDia[par[0]]--; folgasNoDia[par[1]]--;
                corrida[i] = corridaAnt; domSeguidos[i] = domAnt; ultimoPar[i] = parAnt;
                if (nos > 3_000_000L) return false;
            }
            return false;
        }
    }
}
