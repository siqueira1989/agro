package Security;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class RedactionTest {

    @Test
    void mascaraCnpjFormatadoNumericoEAlfanumerico() {
        String r = Redactor.redact("Parceiro 12.345.678/0001-90 e 12345678000190 e 12.ABC.345/01DE-35 cadastrados");
        assertFalse(r.contains("12.345.678/0001-90"));
        assertFalse(r.contains("12345678000190"));
        assertFalse(r.contains("12.ABC.345/01DE-35"));
        assertTrue(r.contains("[CNPJ]"));
    }

    @Test
    void mascaraCpfCepEMoeda() {
        String r = Redactor.redact("cpf 123.456.789-09, CEP 01310-100, total R$ 12.345,67 e R$1500");
        assertFalse(r.contains("123.456.789-09"));
        assertFalse(r.contains("01310-100"));
        assertFalse(r.contains("12.345,67"));
        assertFalse(r.contains("1500"));
    }

    @Test
    void mascaraParesChaveValorSensiveis() {
        String r = Redactor.redact("{\"cnpj\":\"11222333000181\",\"cep\":\"01310100\",\"valor\":3500.50,"
                + "\"chavepix\":\"fulano@x.com\",\"senha\":\"segredo\",\"nome\":\"Fazenda Boa Vista\"}");
        assertFalse(r.contains("11222333000181"));
        assertFalse(r.contains("01310100"));
        assertFalse(r.contains("3500.50"));
        assertFalse(r.contains("fulano@x.com"));
        assertFalse(r.contains("segredo"));
        assertTrue(r.contains("Fazenda Boa Vista"), "dado não sensível permanece legível");

        String q = Redactor.redact("salario=4200.00&conta=12345-6&agencia=0001 periodo=2026-11");
        assertFalse(q.contains("4200.00"));
        assertFalse(q.contains("12345-6"));
        assertTrue(q.contains("periodo=2026-11"));
    }

    @Test
    void mascaraValoresEcoadosPeloPostgres() {
        String en = Redactor.redact("ERROR: duplicate key value violates unique constraint \"pessoacnpj_cnpjpessoacnpj_key\"\n"
                + "  Detail: Key (cnpjpessoacnpj)=(Empresa X 99) already exists.");
        assertFalse(en.contains("Empresa X 99"));
        assertTrue(en.contains("Key (cnpjpessoacnpj)=(***)"));

        String pt = Redactor.redact("ERRO: o valor nulo na coluna viola a restrição não-nula\n"
                + "  Detalhe: A linha que falhou contém (10, Fazenda, rua secreta 123, 99.999,00).");
        assertFalse(pt.contains("rua secreta"));

        String fk = Redactor.redact("Detalhe: Chave (idpessoa)=(42) não está presente na tabela \"pessoa\".");
        assertFalse(fk.contains("=(42)"));
    }

    @Test
    void textoComumENuloNaoSaoAfetados() {
        assertNull(Redactor.redact(null));
        assertEquals("", Redactor.redact(""));
        String s = "Safra 2026 cadastrada com sucesso para a quadra Q3";
        assertEquals(s, Redactor.redact(s));
    }

    @Test
    void streamRedigeStackTraceEMensagens() {
        ByteArrayOutputStream destino = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(new RedactingOutputStream(destino, StandardCharsets.UTF_8), true, StandardCharsets.UTF_8);

        new SQLException("ERROR: duplicate key\n  Detail: Key (cnpjpessoacnpj)=(12.345.678/0001-90) already exists.")
                .printStackTrace(ps);
        ps.println("Erro ao salvar parceiro cnpj=12345678000190 cep=01310-100");
        ps.flush();

        String log = destino.toString(StandardCharsets.UTF_8);
        assertFalse(log.contains("12.345.678/0001-90"));
        assertFalse(log.contains("12345678000190"));
        assertFalse(log.contains("01310-100"));
        assertTrue(log.contains("SQLException"), "o stack trace continua útil para diagnóstico");
    }

    @Test
    void streamSegurALinhaParcialAteOFimDaLinha() {
        ByteArrayOutputStream destino = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(new RedactingOutputStream(destino, StandardCharsets.UTF_8), true, StandardCharsets.UTF_8);
        ps.print("cnpj 12.345.678/");
        ps.flush();
        assertEquals(0, destino.size(), "meio de um CNPJ não pode escapar antes de redigir");
        ps.println("0001-90");
        assertFalse(destino.toString(StandardCharsets.UTF_8).contains("0001-90"));
        ps.print("sem quebra");
        ps.close();
        assertTrue(destino.toString(StandardCharsets.UTF_8).endsWith("sem quebra"), "fechamento emite o resto");
    }

    @Test
    void excecaoRedigidaParaOLogPreservaClassePilhaECausa() {
        SQLException proxima = new SQLException("Batch entry 0 ... Key (cnpjpessoacnpj)=(11222333000181) already exists.");
        SQLException sql = new SQLException("ERROR: duplicate key; Failing row contains (5, 12.345.678/0001-90, rua x)");
        sql.setNextException(proxima);
        RuntimeException topo = new RuntimeException("Falha ao salvar cnpj=12345678000190", sql);

        Throwable limpa = Redactor.sanitize(topo);
        java.io.StringWriter sw = new java.io.StringWriter();
        limpa.printStackTrace(new java.io.PrintWriter(sw));
        String log = sw.toString();

        assertFalse(log.contains("12345678000190"));
        assertFalse(log.contains("12.345.678/0001-90"));
        assertFalse(log.contains("11222333000181"));
        assertTrue(log.startsWith("java.lang.RuntimeException: Falha ao salvar"), log);
        assertTrue(log.contains("Caused by: java.sql.SQLException"));
        assertTrue(log.contains("RedactionTest"), "a pilha original é mantida");
        assertNull(Redactor.sanitize(null));
    }

    @Test
    void mensagemAoClienteNaoExpoeDetalhesDeBanco() {
        SQLException sql = new SQLException("ERROR: duplicate key ... Key (cnpjpessoacnpj)=(12.345.678/0001-90) already exists.");
        String msg = SafeLog.mensagemCliente(new RuntimeException("wrap", sql));
        assertFalse(msg.contains("12.345.678"));
        assertFalse(msg.contains("cnpjpessoacnpj"), "nem nome de coluna/estrutura do banco");
        assertTrue(msg.matches(".*AGRO-[A-Z0-9]{6}.*"), msg);

        String integ = SafeLog.mensagemCliente(new DataIntegrityException("Falha de autenticação AES-GCM (pagamento.conta)"));
        assertFalse(integ.contains("pagamento.conta"));
    }

    @Test
    void mensagemDeNegocioERedigidaMasPreservada() {
        String msg = SafeLog.mensagemCliente(new IllegalArgumentException("Quantidade maior que o estoque disponível de R$ 1.234,00"));
        assertTrue(msg.startsWith("Quantidade maior que o estoque disponível"));
        assertFalse(msg.contains("1.234,00"));
        assertEquals("Erro inesperado.", SafeLog.mensagemCliente(null));
        assertEquals("Erro inesperado (NullPointerException).", SafeLog.mensagemCliente(new NullPointerException()));
    }
}
