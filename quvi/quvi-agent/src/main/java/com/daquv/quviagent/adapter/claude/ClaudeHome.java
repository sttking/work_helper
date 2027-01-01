package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.daquv.quviagent.sandbox.BareHome;
import com.daquv.quviagent.sandbox.OrchestratorHome;

/**
 * Claude 계정의 설정 디렉토리 중 컨테이너에 가는 것 — 로그인 파일(맨 위 칸의 일반 파일)과 이 대화의 기록(`projects/<작업 디렉토리>/<기록
 * 이름>.jsonl` 과 같은 이름의 폴더)뿐이다. 같은 디렉토리를 쓰는 다른 대화의 기록은 가지 않는다.
 *
 * <p>돌아오는 것은 더 좁다 — 맨 위 칸에서는 자격 증명 파일 하나뿐이다. 계정은 여러 사람의 대화가 함께 쓰므로, 모델의 코드가 고친 설정 파일이 다른
 * 대화로 건너가면 안 된다.
 *
 * <p>계약: {@code record} 는 부를 때마다 읽는다 — 새 대화의 기록 이름은 사이드카가 열린 뒤에야 알려지고, 돌려받는 것은 그 뒤다.
 */
final class ClaudeHome implements OrchestratorHome {

    static final String CONTAINER_DIR = "/work/.orchestrator/claude";
    private static final String DAEMON = "/opt/quring/sidecar/claude/dist/daemon.js";
    private static final String CREDENTIALS = ".credentials.json";
    private static final Pattern LOGIN_FILE = Pattern.compile("[A-Za-z0-9._-]+");

    private final Path dir;
    private final Supplier<String> record;

    ClaudeHome(Path dir, Supplier<String> record) {
        this.dir = dir;
        this.record = record;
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
    public String keeper() {
        return DAEMON;
    }

    @Override
    public List<String> filesIn() throws IOException {
        List<String> names = new ArrayList<>();
        try (Stream<Path> top = Files.list(dir)) {
            top.filter(p -> Files.isRegularFile(p) && LOGIN_FILE.matcher(p.getFileName().toString()).matches())
                    .forEach(p -> names.add(p.getFileName().toString()));
        }
        String id = record.get();
        Path projects = dir.resolve("projects");
        if (id == null || !safeId(id) || !Files.isDirectory(projects)) {
            return names;
        }
        try (Stream<Path> cwds = Files.list(projects)) {
            for (Path cwd : (Iterable<Path>) cwds::iterator) {
                Path file = cwd.resolve(id + ".jsonl");
                if (Files.isRegularFile(file)) {
                    names.add(dir.relativize(file).toString().replace('\\', '/'));
                }
                Path tree = cwd.resolve(id);
                if (Files.isDirectory(tree)) {
                    try (Stream<Path> walk = Files.walk(tree)) {
                        walk.filter(Files::isRegularFile)
                                .forEach(p -> names.add(dir.relativize(p).toString().replace('\\', '/')));
                    }
                }
            }
        }
        return names;
    }

    @Override
    public boolean takesBack(String name) {
        if (!name.contains("/")) {
            return name.equals(CREDENTIALS);
        }
        String id = record.get();
        if (id == null || !safeId(id)) {
            return false;
        }
        String[] parts = name.split("/");
        // projects/<작업 디렉토리>/<기록 이름>.jsonl, 또는 projects/<작업 디렉토리>/<기록 이름>/…
        return parts.length >= 3 && parts[0].equals("projects") && LOGIN_FILE.matcher(parts[1]).matches()
                && (parts.length == 3 ? parts[2].equals(id + ".jsonl") : parts[2].equals(id));
    }

    private static boolean safeId(String id) {
        return !id.isBlank() && LOGIN_FILE.matcher(id).matches();
    }
}
