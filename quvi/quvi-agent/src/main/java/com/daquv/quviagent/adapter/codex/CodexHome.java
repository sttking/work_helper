package com.daquv.quviagent.adapter.codex;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.daquv.quviagent.sandbox.OrchestratorHome;

/**
 * Codex 계정의 홈 중 컨테이너에 가는 것 — 로그인 파일(맨 위 칸의 일반 파일)과 이 대화의 thread 기록
 * (`sessions/<연>/<월>/<일>/rollout-<시각>-<thread id>.jsonl`)뿐이다. 같은 홈을 쓰는 다른 대화의 기록은 가지 않는다.
 *
 * <p>돌아오는 것은 더 좁다 — 맨 위 칸에서는 자격 증명 파일 하나뿐이다. 계정은 여러 사람의 대화가 함께 쓰므로, 모델의 코드가 고친
 * {@code config.toml} 같은 설정 파일이 다른 대화로 건너가면 안 된다.
 *
 * <p>계약: {@code thread} 는 부를 때마다 읽는다 — 새 thread 의 id 는 첫 말이 돌아온 뒤에야 알려진다.
 */
final class CodexHome implements OrchestratorHome {

    static final String CONTAINER_DIR = "/work/.orchestrator/codex";
    private static final String CREDENTIALS = "auth.json";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]+");

    private final Path dir;
    private final Supplier<String> thread;

    CodexHome(Path dir, Supplier<String> thread) {
        this.dir = dir;
        this.thread = thread;
    }

    @Override
    public Path hostDir() {
        return dir;
    }

    @Override
    public String containerDir() {
        return CONTAINER_DIR;
    }

    @Override
    public List<String> filesIn() throws IOException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> top = Files.list(dir)) {
            top.filter(p -> Files.isRegularFile(p) && NAME.matcher(p.getFileName().toString()).matches())
                    .forEach(p -> names.add(p.getFileName().toString()));
        }
        String id = thread.get();
        Path sessions = dir.resolve("sessions");
        if (id == null || !NAME.matcher(id).matches() || !Files.isDirectory(sessions)) {
            return names;
        }
        try (Stream<Path> walk = Files.walk(sessions)) {
            walk.filter(p -> Files.isRegularFile(p) && isRecordOf(p.getFileName().toString(), id))
                    .forEach(p -> names.add(dir.relativize(p).toString().replace('\\', '/')));
        }
        return names;
    }

    @Override
    public boolean takesBack(String name) {
        if (!name.contains("/")) {
            return name.equals(CREDENTIALS);
        }
        String id = thread.get();
        if (id == null || !NAME.matcher(id).matches()) {
            return false;
        }
        String[] parts = name.split("/");
        return parts.length >= 2 && parts[0].equals("sessions")
                && Arrays.stream(parts, 1, parts.length - 1).allMatch(p -> NAME.matcher(p).matches())
                && isRecordOf(parts[parts.length - 1], id);
    }

    private static boolean isRecordOf(String file, String id) {
        return file.startsWith("rollout-") && file.endsWith("-" + id + ".jsonl");
    }
}
