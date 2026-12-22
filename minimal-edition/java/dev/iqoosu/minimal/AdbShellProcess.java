package dev.iqoosu.minimal;

import io.github.muntashirakon.adb.AdbStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

final class AdbShellProcess extends Process {
    private final AdbIdentity identity;
    private final AdbStream stream;
    private volatile boolean finished;
    private final InputStream output = new InputStream() {
        @Override public int read() throws IOException {
            byte[] single = new byte[1];
            return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
        }
        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (finished) return -1;
            try {
                int count = stream.read(bytes, offset, length);
                if (count < 0) destroy();
                return count;
            } catch (IOException error) {
                boolean closed = stream.isClosed();
                destroy();
                if (closed) return -1;
                throw error;
            }
        }
        @Override public void close() { destroy(); }
    };

    AdbShellProcess(AdbIdentity identity, AdbStream stream) {
        this.identity = identity;
        this.stream = stream;
    }

    @Override public InputStream getInputStream() { return output; }
    @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
    @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
    @Override public boolean isAlive() { return !finished; }
    @Override public synchronized int waitFor() throws InterruptedException {
        while (!finished) wait();
        return 0;
    }
    @Override public synchronized boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        while (!finished) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        return true;
    }
    @Override public int exitValue() {
        if (!finished) throw new IllegalThreadStateException();
        return 0;
    }
    @Override public synchronized void destroy() {
        if (finished) return;
        finished = true;
        try { stream.close(); } catch (IOException ignored) { }
        try { identity.disconnect(); } catch (IOException ignored) { }
        notifyAll();
    }
    @Override public Process destroyForcibly() { destroy(); return this; }
}
