package com.daquv.quviagent.sandbox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 시험이 쓰는 docker — 컨테이너와 볼륨을 메모리에 두고, 부른 명령을 모두 적는다. */
final class FakeDocker implements Docker {

    record Box(String name, Map<String, String> labels, String image, boolean running, List<String> runArgs) {
        Box withRunning(boolean value) {
            return new Box(name, labels, image, value, runArgs);
        }
    }

    record Exec(List<String> args, String stdin) {
    }

    /** {@link #stream} 한 번 — 받은 표준입력의 바이트까지 적는다. */
    record Stream(List<String> args, byte[] stdin) {
    }

    final Map<String, Box> containers = new LinkedHashMap<>();
    final Map<String, String> volumes = new LinkedHashMap<>();
    final List<List<String>> calls = new ArrayList<>();
    final List<Exec> execs = new ArrayList<>();
    final List<Stream> streams = new ArrayList<>();
    DockerResult nextExec = new DockerResult(0, "", 0, false);
    /** 비어 있지 않으면 다음 {@link #exec} 의 명령이 끝나기 전에 docker 가 끊겨, 클라이언트가 이 말을 표준오류에 하고 끝난다. */
    String lostWhileRunning = "";
    /** {@link #run} 으로 부른 exec 의 답 — 명령이 아니라 살피는 스크립트다. */
    DockerResult nextRunExec = new DockerResult(0, "", 0, false);
    /** 컨테이너에 백그라운드 작업이 도는가 — 그것을 살피는 스크립트의 답이다. */
    boolean background;
    DockerResult nextStream = new DockerResult(0, "", 0, false);
    byte[] nextStreamOut = new byte[0];
    boolean down;
    /** 비어 있지 않으면 docker 명령이 데몬에 닿지 못해 이 말을 하고 실패한다. */
    String unreachable = "";
    /** 켜면 다음 {@link #exec} 가 기다리다 끊긴 것처럼 끝난다 — interrupt 표시를 세우고 던진다. */
    boolean interruptExec;

    @Override
    public synchronized DockerResult run(List<String> args, Duration timeout) throws IOException {
        calls.add(List.copyOf(args));
        if (down) {
            throw new IOException("docker is not running");
        }
        if (!unreachable.isEmpty()) {
            return fail(unreachable);
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("interrupted while waiting for docker");
        }
        String verb = args.get(0);
        String last = args.get(args.size() - 1);
        switch (verb) {
            case "volume":
                return volume(args, last);
            case "run":
                return runContainer(args, last);
            case "inspect":
                return inspect(last);
            case "exec":
                return args.contains(ContainerArgs.BACKGROUND_SCRIPT)
                        ? new DockerResult(0, background ? "found\n" : "none\n", 0, false) : nextRunExec;
            case "start":
                return change(last, true);
            case "stop":
                return change(last, false);
            case "rm":
                return containers.remove(last) == null ? fail("Error: No such container: " + last) : ok();
            default:
                return fail("unknown command " + verb);
        }
    }

    @Override
    public synchronized DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars)
            throws IOException {
        calls.add(List.copyOf(args));
        execs.add(new Exec(List.copyOf(args), stdin));
        if (interruptExec) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for docker");
        }
        return new DockerResult(nextExec.exitCode(), nextExec.output(), nextExec.outputChars(), nextExec.timedOut(),
                lostWhileRunning.isEmpty() ? ContainerArgs.ENDED : lostWhileRunning);
    }

    @Override
    public synchronized DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout)
            throws IOException {
        if (down) {
            throw new IOException("docker is not running");
        }
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        stdin.transferTo(in);
        streams.add(new Stream(List.copyOf(args), in.toByteArray()));
        stdout.write(nextStreamOut);
        return nextStream;
    }

    @Override
    public java.util.Map<String, String> clientEnv() {
        return java.util.Map.of();
    }

    long count(String verb) {
        return calls.stream().filter(c -> c.get(0).equals(verb) && (!verb.equals("volume") || true)).count();
    }

    long count(String verb, String sub) {
        return calls.stream().filter(c -> c.get(0).equals(verb) && c.size() > 1 && c.get(1).equals(sub)).count();
    }

    private DockerResult volume(List<String> args, String last) {
        switch (args.get(1)) {
            case "create": {
                String device = args.stream().filter(a -> a.startsWith("device=")).findFirst().orElse("device=").substring(7);
                volumes.put(last, device);
                return ok();
            }
            case "inspect":
                return volumes.containsKey(last) ? new DockerResult(0, volumes.get(last) + "\n", 0, false)
                        : fail("Error: No such volume: " + last);
            case "rm":
                return volumes.remove(last) == null ? fail("Error: No such volume: " + last) : ok();
            default:
                return fail("unknown volume command");
        }
    }

    private DockerResult runContainer(List<String> args, String image) {
        String name = args.get(args.indexOf("--name") + 1);
        if (containers.containsKey(name)) {
            return new DockerResult(125, "Conflict. The container name \"" + name + "\" is already in use", 0, false);
        }
        Map<String, String> labels = new LinkedHashMap<>();
        for (int i = 0; i < args.size() - 1; i++) {
            if (args.get(i).equals("--label")) {
                String[] kv = args.get(i + 1).split("=", 2);
                labels.put(kv[0], kv[1]);
            }
        }
        containers.put(name, new Box(name, labels, image, true, List.copyOf(args)));
        return ok();
    }

    private DockerResult inspect(String name) throws IOException {
        Box box = containers.get(name);
        if (box == null) {
            return fail("Error: No such container: " + name);
        }
        Map<String, Object> doc = Map.of("Config", Map.of("Labels", box.labels(), "Image", box.image()), "State",
                Map.of("Running", box.running()));
        return new DockerResult(0, new ObjectMapper().writeValueAsString(List.of(doc)), 0, false);
    }

    private DockerResult change(String name, boolean running) {
        Box box = containers.get(name);
        if (box == null) {
            return fail("Error: No such container: " + name);
        }
        containers.put(name, box.withRunning(running));
        return ok();
    }

    private static DockerResult ok() {
        return new DockerResult(0, "", 0, false);
    }

    private static DockerResult fail(String message) {
        return new DockerResult(1, message, 0, false);
    }
}
