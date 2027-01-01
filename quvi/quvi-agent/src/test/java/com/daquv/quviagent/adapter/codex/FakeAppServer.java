package com.daquv.quviagent.adapter.codex;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.List;

import com.daquv.quviagent.adapter.process.ProcessSpec;
import com.daquv.quviagent.adapter.process.SessionProcess;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * app-server 의 가짜 — 어댑터가 쓴 줄을 모으고, 시험이 app-server 의 줄을 넣어 준다. 띄운 프로세스와 그 명세를 적어 둔다. thread 를 열 때마다 오는
 * {@code config/read} 는 {@link #config} 로 스스로 답하고, 시험이 기다리는 줄에 넣지 않는다.
 */
final class FakeAppServer implements SessionProcessLauncher {

    private static final String END = "\u0000end";

    /** Codex 가 읽었다고 말할 설정. null 이면 거절한다. */
    volatile String config = "{}";

    /** 프로세스 하나. */
    final class Process implements SessionProcess {
        private final BlockingQueue<String> written = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> stdout = new LinkedBlockingQueue<>();
        final List<String> allWritten = new CopyOnWriteArrayList<>();
        volatile boolean destroyed;

        @Override
        public void writeLine(String line) throws IOException {
            if (destroyed) {
                throw new IOException("the process is gone");
            }
            allWritten.add(line);
            JsonNode request = JsonMappers.DEFAULT.readTree(line);
            if ("config/read".equals(request.path("method").asText())) {
                feed("{\"id\":" + request.path("id") + (config == null ? ",\"error\":{\"code\":-32600,\"message\":\"no config\"}}"
                        : ",\"result\":{\"config\":" + config + "}}"));
                return;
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

        @Override
        public boolean waitForExit(Duration timeout) {
            return destroyed;
        }

        @Override
        public void destroy() {
            destroyed = true;
            stdout.add(END);
        }

        void feed(String line) {
            stdout.add(line);
        }

        /** app-server 가 말없이 끝났다. */
        void exit() {
            stdout.add(END);
        }

        String awaitWritten() throws InterruptedException {
            String line = written.poll(5, TimeUnit.SECONDS);
            if (line == null) {
                throw new AssertionError("the adapter wrote nothing");
            }
            return line;
        }
    }

    final List<ProcessSpec> specs = new CopyOnWriteArrayList<>();
    final List<Process> processes = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Process> fresh = new LinkedBlockingQueue<>();

    @Override
    public SessionProcess start(ProcessSpec spec) {
        Process process = new Process();
        specs.add(spec);
        processes.add(process);
        fresh.add(process);
        return process;
    }

    /** 새로 띄운 프로세스. */
    Process awaitStarted() throws InterruptedException {
        Process p = fresh.poll(5, TimeUnit.SECONDS);
        if (p == null) {
            throw new AssertionError("no process was started");
        }
        return p;
    }
}
