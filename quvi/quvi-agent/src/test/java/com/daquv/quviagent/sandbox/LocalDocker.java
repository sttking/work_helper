package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Runs what {@code docker exec} and the one-shot writer would run, with {@code /work} standing at {@code box}. */
record LocalDocker(Path box) implements Docker {

    @Override
    public DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout) throws IOException {
        List<String> command = new ArrayList<>();
        int tar = args.indexOf("tar");
        if (tar > 0) {
            command.addAll(args.subList(tar, args.size()));
        } else {
            int script = args.indexOf("-c") + 1;
            // the owner cannot be changed without root
            command.addAll(List.of("sh", "-c", "chown() { :; }\n" + args.get(script).replace("/work", box.toString())));
            command.addAll(args.subList(script + 1, args.size()));
        }
        Path in = Files.createTempFile("local-docker", ".in");
        Path err = Files.createTempFile("local-docker", ".err");
        try {
            Files.write(in, stdin.readAllBytes());
            ProcessBuilder builder = new ProcessBuilder(command).redirectInput(in.toFile()).redirectError(err.toFile());
            if (Files.isDirectory(box)) {
                builder.directory(box.toFile());
            }
            Process p = builder.start();
            p.getInputStream().transferTo(stdout);
            if (!p.waitFor(timeout.toSeconds(), TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("timed out");
            }
            String said = Files.readString(err);
            return new DockerResult(p.exitValue(), said, said.length(), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            Files.deleteIfExists(in);
            Files.deleteIfExists(err);
        }
    }

    @Override
    public DockerResult run(List<String> args, Duration timeout) {
        throw new UnsupportedOperationException();
    }

    @Override
    public DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Map<String, String> clientEnv() {
        return Map.of();
    }
}
