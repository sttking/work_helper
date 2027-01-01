package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.daquv.quviagent.adapter.process.SessionProcess;

/** 통로의 가짜 — 어댑터가 쓴 줄을 모으고, 시험이 사이드카의 줄을 넣어 준다. */
final class FakeSessionProcess implements SessionProcess {

    private static final String END = "\u0000end";

    private final BlockingQueue<String> written = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> stdout = new LinkedBlockingQueue<>();
    private volatile boolean destroyed;
    private volatile boolean exited;

    @Override
    public void writeLine(String line) throws IOException {
        if (destroyed || exited) {
            throw new IOException("the process is gone");
        }
        written.add(line);
    }

    @Override
    public String readLine() throws IOException {
        try {
            String line = stdout.take();
            if (line.equals(END)) {
                stdout.add(END);
                return null;
            }
            return line;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    /** 기다리면 끝난다 — 사이드카의 다리는 세션이 닫히면 스스로 끝난다. */
    @Override
    public boolean waitForExit(Duration timeout) {
        endOfStream();
        return true;
    }

    @Override
    public void destroy() {
        destroyed = true;
        stdout.add(END);
    }

    boolean destroyed() {
        return destroyed;
    }

    /** 사이드카가 한 줄을 냈다. */
    void feed(String line) {
        stdout.add(line);
    }

    /** 사이드카가 말없이 끝났다. */
    void endOfStream() {
        exited = true;
        stdout.add(END);
    }

    /** 어댑터가 쓴 다음 줄. */
    String awaitWritten() throws InterruptedException {
        String line = written.poll(5, TimeUnit.SECONDS);
        if (line == null) {
            throw new AssertionError("the adapter wrote nothing");
        }
        return line;
    }

    boolean nothingWritten() {
        return written.isEmpty();
    }

    List<String> allWritten() {
        return List.copyOf(written);
    }
}
