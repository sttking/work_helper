package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 올린 zip 이 어느 폴더에 풀렸고 다 풀렸는지의 기록 — session 맨 위의 파일({@value SessionWorkspaceService#UNPACKED})에 둔다. 폴더는
 * 이름이 겹치면 비켜 서므로 zip 이름만으로는 알 수 없다.
 */
final class UnpackedZips {

    record Unpacked(String folder, boolean partly) {}

    synchronized void add(Path sessionDir, String zipName, Unpacked unpacked) throws IOException {
        Map<String, Unpacked> all = read(sessionDir);
        all.put(zipName, unpacked);
        write(sessionDir, all);
    }

    synchronized Optional<Unpacked> remove(Path sessionDir, String zipName) throws IOException {
        Map<String, Unpacked> all = read(sessionDir);
        Unpacked gone = all.remove(zipName);
        if (gone != null) {
            write(sessionDir, all);
        }
        return Optional.ofNullable(gone);
    }

    synchronized Set<String> partly(Path sessionDir) throws IOException {
        return read(sessionDir).entrySet().stream().filter(e -> e.getValue().partly()).map(Map.Entry::getKey)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    // 한 줄에 zip 하나: 이름 \t 폴더 \t (all | partly). 이름에는 제어 문자가 없다.
    private static Map<String, Unpacked> read(Path sessionDir) throws IOException {
        Map<String, Unpacked> out = new LinkedHashMap<>();
        Path file = sessionDir.resolve(SessionWorkspaceService.UNPACKED);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return out;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            // 샌드박스의 명령이 이 디렉토리에 쓸 수 있는 단계가 있다 — 풀 때 짓지 않는 폴더 이름은 믿고 지우지 않는다.
            if (f.length != 3 || !SessionWorkspaceService.mayUnpackInto(f[1])) continue;
            out.put(f[0], new Unpacked(f[1], "partly".equals(f[2])));
        }
        return out;
    }

    private static void write(Path sessionDir, Map<String, Unpacked> all) throws IOException {
        StringBuilder sb = new StringBuilder();
        all.forEach((name, u) -> sb.append(name).append('\t').append(u.folder()).append('\t')
                .append(u.partly() ? "partly" : "all").append('\n'));
        SessionWorkspaceService.writeNoFollow(sessionDir.resolve(SessionWorkspaceService.UNPACKED),
                sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}
