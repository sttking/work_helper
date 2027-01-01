package com.daquv.quviagent.adapter.codex;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화의 Codex 기록(`sessions/<연>/<월>/<일>/rollout-<시각>-<thread id>.jsonl`)을 한 계정의 홈에서 다른 계정의 홈으로 같은 자리에
 * 옮겨 적는다 — thread 를 다시 여는 쪽이 기록을 그 홈에서만 찾기 때문이다. 원본은 그대로 둔다. 옮기지 못하면 전에 두고 간 옛 기록도 새 홈에서
 * 지운다 — 남으면 최근 턴이 빠진 채 온전한 기록처럼 이어진다.
 */
@Slf4j
public final class CodexRecordCopy {

    private CodexRecordCopy() {
    }

    /** @return 기록 파일을 옮겨 적었으면 true. 원본에 기록이 없거나 옮기지 못했으면 false */
    public static boolean copy(Path from, Path to, String threadId) {
        if (from == null || to == null || threadId == null || threadId.isBlank() || from.equals(to)
                || threadId.contains("/") || threadId.contains("\\") || threadId.contains("..")) {
            return false;
        }
        boolean copied = copyFound(from, to, threadId);
        if (!copied) {
            discard(to, threadId);
        }
        return copied;
    }

    private static boolean copyFound(Path from, Path to, String threadId) {
        Path sessions = from.resolve("sessions");
        if (!Files.isDirectory(sessions)) {
            return false;
        }
        boolean copied = false;
        try (Stream<Path> walk = Files.walk(sessions)) {
            for (Path file : (Iterable<Path>) walk::iterator) {
                if (isRecordOf(file, threadId)) {
                    Path target = to.resolve("sessions").resolve(sessions.relativize(file).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                    copied = true;
                }
            }
        } catch (IOException e) {
            log.warn("[codex-account] 대화 기록을 옮겨 적지 못했다 — from={} to={}: {}", from.getFileName(), to.getFileName(),
                    e.getClass().getSimpleName());
            return false;
        }
        return copied;
    }

    private static void discard(Path home, String threadId) {
        Path sessions = home.resolve("sessions");
        if (!Files.isDirectory(sessions)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(sessions)) {
            for (Path file : walk.filter(f -> isRecordOf(f, threadId)).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("[codex-account] 옛 대화 기록을 지우지 못했다 — home={}: {}", home.getFileName(), e.getClass().getSimpleName());
        }
    }

    private static boolean isRecordOf(Path file, String threadId) {
        String name = String.valueOf(file.getFileName());
        return Files.isRegularFile(file) && name.startsWith("rollout-") && name.endsWith("-" + threadId + ".jsonl");
    }
}
