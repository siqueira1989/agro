package Security;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;

/**
 * OutputStream que acumula por linha e aplica {@link Redactor} antes de
 * repassar ao destino. Instalado sobre System.out/System.err pela
 * {@link SecurityBootstrap}, cobre de forma centralizada os
 * {@code System.out.println(...)} e {@code e.printStackTrace()} espalhados
 * pelo código (inclusive mensagens de PSQLException que ecoam valores).
 *
 * Linhas parciais só são emitidas no fechamento ou se excederem o limite
 * (evita que um dado seja dividido entre dois flushes e escape da regex).
 */
public final class RedactingOutputStream extends OutputStream {

    private static final int MAX_LINE = 64 * 1024;

    private final OutputStream target;
    private final Charset charset;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream(256);

    public RedactingOutputStream(OutputStream target, Charset charset) {
        this.target = target;
        this.charset = charset;
    }

    @Override
    public synchronized void write(int b) throws IOException {
        line.write(b);
        if (b == '\n') emit();
        else if (line.size() >= MAX_LINE) emit();
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) throws IOException {
        for (int i = off; i < off + len; i++) write(b[i]);
    }

    @Override
    public synchronized void flush() throws IOException {
        // Linha incompleta permanece no buffer até o '\n'.
        target.flush();
    }

    @Override
    public synchronized void close() throws IOException {
        if (line.size() > 0) emit();
        target.flush();
    }

    private void emit() throws IOException {
        String s = line.toString(charset);
        line.reset();
        target.write(Redactor.redact(s).getBytes(charset));
        target.flush();
    }
}
