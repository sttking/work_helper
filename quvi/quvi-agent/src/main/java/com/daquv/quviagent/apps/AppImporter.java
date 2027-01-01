package com.daquv.quviagent.apps;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 시작할 때 {@code quvi.apps.import-dir} 아래의 앱을 저장소로 가져온다 — {@code <앱 디렉터리>/manifest.json} 과 정적 파일, 그리고 모든
 * 번들에 {@code _kit/} 아래로 들어가는 공유 {@code _kit/} 디렉터리(제품 jar 안의 pre-built 와 같은 모양).
 *
 * <p>해시로 멱등하다 — 같은 내용은 건너뛰고 다른 내용은 새 해시로 갱신한다. 여러 인스턴스가 동시에 돌아도 저장소의 기본 키·조건부 갱신이
 * 한 쪽만 적용한다. 앱 하나가 깨져 있어도(매니페스트·id 충돌·경로 이탈·심볼릭 링크·글이 아닌 파일·한도 초과) 그 앱만 이유 한 줄을 남기고
 * 건너뛴다 — 시작을 막지 않는다.
 */
@Slf4j
@Component
@ConditionalOnExpression("!'${quvi.apps.import-dir:}'.trim().isEmpty()")
class AppImporter implements ApplicationRunner {

    private final String importDir;
    private final AppStore store;
    private final AppLimits limits;
    private final ObjectMapper json;

    AppImporter(@Value("${quvi.apps.import-dir:}") String importDir, AppStore store, AppLimits limits,
                ObjectMapper json) {
        this.importDir = importDir.trim();
        this.store = store;
        this.limits = limits;
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            importAll(Path.of(importDir));
        } catch (RuntimeException e) {
            log.warn("apps import: stopped — {}", e.toString());
        }
    }

    /** @return 앱 디렉터리마다 한 줄 — 로그에 남긴 것과 같다 */
    List<String> importAll(Path root) {
        List<String> report = new ArrayList<>();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return note(report, "apps import: skipped — the import directory is missing or a symbolic link", true);
        }
        Map<String, byte[]> kit = new LinkedHashMap<>();
        String kitProblem = null;
        Path kitDir = root.resolve(Bundle.KIT_DIR);
        if (Files.exists(kitDir, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (Files.isSymbolicLink(kitDir) || !Files.isDirectory(kitDir)) {
                    throw new AppRejectedException("it is a symbolic link or not a directory");
                }
                kit.putAll(readTree(kitDir));
            } catch (IOException | AppRejectedException e) {
                kitProblem = Bundle.KIT_DIR + ": " + e.getMessage();
            }
        }

        List<Path> dirs;
        try (Stream<Path> children = Files.list(root)) {
            dirs = children.filter(p -> !p.getFileName().toString().startsWith("."))
                    .filter(p -> !p.getFileName().toString().equals(Bundle.KIT_DIR)).sorted().toList();
        } catch (IOException e) {
            return note(report, "apps import: skipped — cannot list the import directory", true);
        }
        for (Path dir : dirs) {
            String name = dir.getFileName().toString();
            if (kitProblem != null) {
                note(report, "apps import: " + name + " — skipped, " + kitProblem, true);
                continue;
            }
            try {
                note(report, "apps import: " + name + " — " + importOne(dir, kit), false);
            } catch (IOException | RuntimeException e) {
                note(report, "apps import: " + name + " — skipped, " + reasonOf(e), true);
            }
        }
        return report;
    }

    private String importOne(Path dir, Map<String, byte[]> kit) throws IOException {
        String name = dir.getFileName().toString();
        if (Files.isSymbolicLink(dir)) {
            throw new AppRejectedException("the directory is a symbolic link");
        }
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw new AppRejectedException("not a directory");
        }
        Map<String, byte[]> own = readTree(dir);
        byte[] manifestBytes = own.get(Bundle.MANIFEST);
        if (manifestBytes == null) {
            throw new AppRejectedException("no " + Bundle.MANIFEST);
        }
        AppManifest manifest = AppManifest.parse(json, manifestBytes, name);

        Map<String, byte[]> all = new LinkedHashMap<>(own);
        for (String path : own.keySet()) {
            if (path.equals(Bundle.KIT_DIR) || path.startsWith(Bundle.KIT_DIR + "/")) {
                throw new AppRejectedException(Bundle.KIT_DIR + "/ is reserved for the shared files");
            }
        }
        kit.forEach((path, bytes) -> all.put(Bundle.KIT_DIR + "/" + path, bytes));
        Bundle bundle = Bundle.of(all, limits);

        store.putBundle(bundle);
        AppStore.Outcome outcome = store.importFromDirectory(manifest, bundle.hash());
        return switch (outcome) {
            case CREATED -> "imported (" + shortHash(bundle) + ")";
            case UPDATED -> "updated (" + shortHash(bundle) + ")";
            case UNCHANGED -> "unchanged";
            case SKIPPED_API_OWNED -> "skipped, the id belongs to an app created through the API";
            case SKIPPED_DELETED -> "skipped, the app was deleted through the API";
        };
    }

    /** 트리를 읽는다 — 심볼릭 링크·일반 파일이 아닌 것·한도를 넘는 것이 하나라도 있으면 던진다. 경로는 루트 기준 '/' 구분이다. */
    private Map<String, byte[]> readTree(Path root) throws IOException {
        Path realRoot = root.toRealPath();
        Map<String, byte[]> out = new LinkedHashMap<>();
        long[] total = {0};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String relative = root.relativize(file).toString().replace('\\', '/');
                if (attrs.isSymbolicLink() || !attrs.isRegularFile()) {
                    throw new AppRejectedException("'" + relative + "' is a symbolic link or not a regular file");
                }
                if (!file.toRealPath().startsWith(realRoot)) {
                    throw new AppRejectedException("'" + relative + "' leaves the directory");
                }
                if (out.size() >= limits.maxFiles()) {
                    throw new AppRejectedException("more than " + limits.maxFiles() + " files");
                }
                if (attrs.size() > limits.maxFileBytes()) {
                    throw new AppRejectedException("'" + relative + "' is larger than " + limits.maxFileBytes() + " bytes");
                }
                total[0] += attrs.size();
                if (total[0] > limits.maxBundleBytes()) {
                    throw new AppRejectedException("files together are larger than " + limits.maxBundleBytes() + " bytes");
                }
                try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    out.put(relative, in.readAllBytes());
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return out;
    }

    private static String reasonOf(Exception e) {
        return e instanceof AppRejectedException ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage();
    }

    private static String shortHash(Bundle bundle) {
        return bundle.hash().substring(0, 12);
    }

    private static List<String> note(List<String> report, String line, boolean problem) {
        report.add(line);
        if (problem) {
            log.warn("{}", line);
        } else {
            log.info("{}", line);
        }
        return report;
    }
}
