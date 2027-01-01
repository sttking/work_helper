package com.daquv.quviagent.ops;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 이 서버의 컨테이너가 쓰는 프로세스·스레드 수와 그 한도 — 한도에 닿으면 새 스레드도 새 명령도 만들지 못해 대화가 열리지 않는다.
 *
 * <p>계약: 읽기만 하고 프로세스도 스레드도 만들지 않는다 — 한도에 닿은 뒤에도 읽혀야 한다.
 */
public class ProcessLimits {

    static final int HIGH_PERCENT = 70;
    static final int CRITICAL_PERCENT = 90;
    private static final int NAMES_SHOWN = 3;

    public enum Level {
        OK, HIGH, CRITICAL;

        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** @param limit 한도가 없으면 null */
    public record Usage(long used, Long limit) {

        public Integer percent() {
            return limit == null || limit <= 0 ? null : (int) (used * 100 / limit);
        }

        public Level level() {
            Integer percent = percent();
            if (percent == null || percent < HIGH_PERCENT) {
                return Level.OK;
            }
            return percent < CRITICAL_PERCENT ? Level.HIGH : Level.CRITICAL;
        }
    }

    /** 끝났지만 거둬지지 않은 프로세스 — 이름마다 많은 것부터 몇 개. */
    public record Zombies(int count, Map<String, Integer> byName) {
    }

    private final Path cgroup;
    private final Path proc;

    public ProcessLimits() {
        this(Path.of("/sys/fs/cgroup"), Path.of("/proc"));
    }

    ProcessLimits(Path cgroup, Path proc) {
        this.cgroup = cgroup;
        this.proc = proc;
    }

    /** 읽을 수 없는 곳(리눅스 컨테이너가 아니다)이면 비어 있다. */
    public Optional<Usage> usage() {
        // cgroup v2 는 바로 아래, v1 은 pids 아래에 둔다.
        for (Path dir : List.of(cgroup, cgroup.resolve("pids"))) {
            try {
                long used = Long.parseLong(Files.readString(dir.resolve("pids.current")).strip());
                String max = Files.readString(dir.resolve("pids.max")).strip();
                return Optional.of(new Usage(used, "max".equals(max) ? null : Long.valueOf(max)));
            } catch (IOException | NumberFormatException e) {
                // 다음 자리를 본다.
            }
        }
        return Optional.empty();
    }

    public int jvmThreads() {
        return ManagementFactory.getThreadMXBean().getThreadCount();
    }

    /** 프로세스마다 파일 하나를 읽는다 — 자주 부르지 않는다. */
    public Optional<Zombies> zombies() {
        Map<String, Integer> names = new HashMap<>();
        int count = 0;
        try (DirectoryStream<Path> processes = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path process : processes) {
                String stat;
                try {
                    stat = new String(Files.readAllBytes(process.resolve("stat")), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    continue; // 읽는 사이 끝났다.
                }
                // "pid (이름) 상태 …" — 이름에 괄호와 빈칸이 들 수 있어 마지막 닫는 괄호로 가른다.
                int open = stat.indexOf('(');
                int close = stat.lastIndexOf(')');
                if (open < 0 || close < open || !stat.startsWith(" Z", close + 1)) {
                    continue;
                }
                count++;
                names.merge(stat.substring(open + 1, close), 1, Integer::sum);
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        Map<String, Integer> top = new LinkedHashMap<>();
        names.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(NAMES_SHOWN).forEach(e -> top.put(e.getKey(), e.getValue()));
        return Optional.of(new Zombies(count, top));
    }
}
