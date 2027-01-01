package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화의 Claude 기록(`projects/<작업 디렉토리>/<기록 이름>.jsonl` 과 같은 이름의 하위 에이전트 디렉토리)을 한 계정의 설정 디렉토리에서
 * 다른 계정의 것으로 옮겨 적는다 — 이어 열기가 기록을 그 디렉토리에서만 찾기 때문이다. 원본은 그대로 둔다. 옮기지 못하면 전에 두고 간
 * 옛 기록도 새 디렉토리에서 지운다 — 남으면 최근 턴이 빠진 채 온전한 기록처럼 이어진다.
 */
@Slf4j
public final class ClaudeRecordCopy {

    private ClaudeRecordCopy() {
    }

    /** @return 기록 파일을 옮겨 적었으면 true. 원본에 기록이 없거나 옮기지 못했으면 false */
    public static boolean copy(Path from, Path to, String recordId) {
        if (from == null || to == null || recordId == null || recordId.isBlank() || from.equals(to)
                || recordId.contains("/") || recordId.contains("\\") || recordId.contains("..")) {
            return false;
        }
        boolean copied = copyFound(from, to, recordId);
        if (!copied) {
            discard(to, recordId);
        }
        return copied;
    }

    private static boolean copyFound(Path from, Path to, String recordId) {
        Path projects = from.resolve("projects");
        if (!Files.isDirectory(projects)) {
            return false;
        }
        boolean copied = false;
        try (Stream<Path> cwds = Files.list(projects)) {
            for (Path cwd : (Iterable<Path>) cwds::iterator) {
                Path record = cwd.resolve(recordId + ".jsonl");
                if (!Files.isRegularFile(record)) {
                    continue;
                }
                Path target = to.resolve("projects").resolve(cwd.getFileName());
                Files.createDirectories(target);
                Files.copy(record, target.resolve(record.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                copyTree(cwd.resolve(recordId), target.resolve(recordId));
                copied = true;
            }
        } catch (IOException e) {
            log.warn("[claude-account] 대화 기록을 옮겨 적지 못했다 — from={} to={}: {}", from.getFileName(), to.getFileName(),
                    e.getClass().getSimpleName());
            return false;
        }
        return copied;
    }

    private static void discard(Path dir, String recordId) {
        Path projects = dir.resolve("projects");
        if (!Files.isDirectory(projects)) {
            return;
        }
        try (Stream<Path> cwds = Files.list(projects)) {
            for (Path cwd : (Iterable<Path>) cwds::iterator) {
                Files.deleteIfExists(cwd.resolve(recordId + ".jsonl"));
            }
        } catch (IOException e) {
            log.warn("[claude-account] 옛 대화 기록을 지우지 못했다 — dir={}: {}", dir.getFileName(), e.getClass().getSimpleName());
        }
    }

    private static void copyTree(Path source, Path target) throws IOException {
        if (!Files.isDirectory(source)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path path : (Iterable<Path>) walk::iterator) {
                Path out = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(out);
                } else if (Files.isRegularFile(path)) {
                    Files.createDirectories(out.getParent());
                    Files.copy(path, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
