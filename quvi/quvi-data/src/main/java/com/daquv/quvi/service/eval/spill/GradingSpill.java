package com.daquv.quvi.service.eval.spill;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * 채점 범위({@link SpillScope})를 연다 — 배포의 spill 경로·힙 예산·디스크 상한을 쥔다.
 *
 * <p>spill 경로가 없으면 범위를 열지 않는다 — 행은 종전처럼 힙 목록이고 결과가 커도 디스크로 가지 않는다.
 */
@Slf4j
@Component
public class GradingSpill {

    // 예산이 작으면 정렬 run 이 그만큼 잘게 쪼개져 파일 수가 행 수에 가까워진다 — 설정이 이보다 작아도 이만큼은 쓴다.
    private static final long MIN_IN_HEAP_CELLS = 40_000;

    private final Path baseDir;
    private final long inHeapCells;
    private final long maxBytes;

    /**
     * @param spillDir     비면 spill 하지 않는다. 앱 기본 경로가 없다 — 컨테이너는 Dockerfile ENV 가 선언한다.
     *                     tmpfs(/tmp)면 spill 이 RAM 으로 간다
     * @param maxSpillSize {@link DataSize} 표기. 비면 디스크 상한 없음
     */
    public GradingSpill(@Value("${app.eval.compare.spill-dir:}") String spillDir,
                        @Value("${app.eval.compare.in-heap-cells:250000}") long inHeapCells,
                        @Value("${app.eval.compare.max-spill-size:5GB}") String maxSpillSize) {
        this.baseDir = spillDir == null || spillDir.isBlank() ? null : Path.of(spillDir);
        this.inHeapCells = Math.max(inHeapCells, MIN_IN_HEAP_CELLS);
        this.maxBytes = maxSpillSize == null || maxSpillSize.isBlank() ? 0 : DataSize.parse(maxSpillSize).toBytes();
    }

    @PostConstruct
    void init() {
        if (baseDir == null) {
            log.info("[eval] 채점 spill 경로 미설정 — gold·pred 결과를 힙에 둔다");
            return;
        }
        try {
            Files.createDirectories(baseDir);
        } catch (IOException | RuntimeException e) {
            log.warn("[eval] 채점 spill 경로 생성 실패 - {} ({}) — 첫 spill 에서 다시 시도한다",
                    baseDir, e.getMessage());
        }
        sweepOrphans();
    }

    /** spill 경로가 없으면 null — 행을 지금처럼 힙 목록에 둔다. */
    public SpillScope open() {
        return baseDir == null ? null : new SpillScope(baseDir, inHeapCells, maxBytes);
    }

    /**
     * 기동 시 잔해 회수 — 범위를 닫으면 파일이 지워지지만 SIGKILL(OOM-kill 포함)은 못 지운다. 기동 시점에는 열린
     * 범위가 없으므로 지워도 된다. 우리가 만든 이름({@value SpillScope#DIR_PREFIX})만 지운다 — 전용이 아닌
     * 디렉토리로 잡은 배포에서 남의 파일을 지우지 않게.
     */
    private void sweepOrphans() {
        if (!Files.isDirectory(baseDir)) {
            return;
        }
        int dirs = 0;
        try (Stream<Path> entries = Files.list(baseDir)) {
            for (Path p : entries.toList()) {
                if (!Files.isDirectory(p) || !p.getFileName().toString().startsWith(SpillScope.DIR_PREFIX)) {
                    continue;
                }
                try {
                    FileSystemUtils.deleteRecursively(p);
                    dirs++;
                } catch (IOException e) {
                    log.warn("[eval] 채점 spill 잔해 삭제 실패 - {} ({})", p, e.getMessage());
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("[eval] 채점 spill 잔해 스윕 실패 - {} ({})", baseDir, e.getMessage());
            return;
        }
        if (dirs > 0) {
            log.warn("[eval] 이전 기동의 채점 spill 잔해 회수 - dirs={} (비정상 종료 흔적)", dirs);
        }
    }
}
