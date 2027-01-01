package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code outputs/} 의 파일이 새 내용으로 바뀔 때 앞 판을 {@value #FOLDER}/ 에 남긴다. 번호가 클수록 나중 판이고, 남긴 판은 그 판이
 * 쓰인 때를 지닌다.
 *
 * <p>불변식: 한 턴이 한 파일을 여러 번 고쳐도 남는 것은 그 턴이 시작할 때의 판 하나다 — 턴 안에서 쓰다 만 것은 남지 않는다. 앞 판을
 * 남기지 못하면 던지고, 부르는 쪽은 그 파일을 바꾸지 않는다. 지우기는 남기지 않는다.
 *
 * <p>사람이 손으로 저장하는 것은 턴과 따로 센다 — 이어 저장한 것은 한 번의 고침이라 그 앞의 판 하나만 남고, 에이전트의 판과 사람의 판이
 * 서로를 덮을 때는 같은 턴 안이라도 덮이는 쪽이 남는다.
 */
final class EarlierVersions {

    /** 앞 판이 가는 폴더 — 파일이 놓인 맨 위 폴더 안에 선다. */
    static final String FOLDER = "earlier versions";

    // 파일 이름은 255 바이트까지다 — 한글 이름은 번호를 붙이면 넘을 수 있어 앞을 줄인다.
    private static final int MAX_STEM_BYTES = 200;

    private final int toKeep;
    // 턴이 이미 바꾼 파일({@code outputs/} 기준 이름). 열쇠는 대화의 디렉토리다.
    private final Map<Path, Set<String>> changedInTurn = new ConcurrentHashMap<>();
    // 사람이 저장한 파일 → 그때의 판({@link SessionWorkspaceService#versionOf}). 지금 서 있는 것이 사람의 것인지는 이 값이 말한다.
    private final Map<Path, Map<String, Saved>> savedByPerson = new ConcurrentHashMap<>();
    private final Map<Path, Object> locks = new ConcurrentHashMap<>();

    /** @param open 이 저장에 이어 저장하면 같은 고침이다 — 턴이 시작하면 닫힌다 */
    private record Saved(String version, boolean open) {}

    /** @param toKeep 파일마다 두는 판의 수. 0 이하면 지우지 않는다 */
    EarlierVersions(int toKeep) {
        this.toKeep = toKeep;
    }

    /** @param path {@code outputs/} 기준 이름 */
    static boolean holds(String path) {
        String[] parts = path.split("/", -1);
        return parts.length > 1 && parts[0].equals(FOLDER) || parts.length > 2 && parts[1].equals(FOLDER);
    }

    void turnBegins(Path sessionDir) {
        changedInTurn.remove(sessionDir);
        saved(sessionDir).replaceAll((path, s) -> new Saved(s.version(), false));
    }

    void forget(Path sessionDir) {
        changedInTurn.remove(sessionDir);
        savedByPerson.remove(sessionDir);
        locks.remove(sessionDir);
    }

    /** {@code path} 를 {@code next} 로 바꾸기 직전에 부른다. */
    void beforeWrite(Path sessionDir, String path, FileBody next) throws IOException {
        Path standing = file(sessionDir, path);
        beforeChange(sessionDir, path, standing, isFile(standing) && next.sameAs(standing));
    }

    /** {@code from} 을 {@code to} 로 옮기기 직전에 부른다. */
    void beforeMove(Path sessionDir, String from, String to) throws IOException {
        Path source = file(sessionDir, from);
        Path standing = file(sessionDir, to);
        if (!isFile(source)) {
            return;
        }
        if (isFile(standing)) {
            beforeChange(sessionDir, to, standing, Files.mismatch(source, standing) < 0);
        }
        // 옮긴 자리의 내용이 이 턴이 쓴 것인지는 옮겨 온 파일이 정한다 — 임시 파일에 쓰고 제자리로 옮기는 것과, 있던 파일의 이름을
        // 바꾼 것이 갈린다.
        Set<String> changed = changed(sessionDir);
        if (changed.remove(from)) {
            changed.add(to);
        } else {
            changed.remove(to);
        }
    }

    /** 사람이 {@code path} 를 {@code next} 로 저장하기 직전에 부른다. 쓴 뒤에는 {@link #afterPersonWrite} 를 부른다. */
    void beforePersonWrite(Path sessionDir, String path, FileBody next) throws IOException {
        Path standing = file(sessionDir, path);
        if (!isFile(standing) || next.sameAs(standing)) {
            return;
        }
        Saved last = saved(sessionDir).get(path);
        if (last == null || !last.open() || !last.version().equals(SessionWorkspaceService.versionOf(standing))) {
            keep(sessionDir, path);
        }
    }

    void afterPersonWrite(Path sessionDir, String path) throws IOException {
        saved(sessionDir).put(path, new Saved(SessionWorkspaceService.versionOf(file(sessionDir, path)), true));
        // 이 턴이 이미 고친 파일이라도, 뒤에 덮으면 사람의 판이 남게.
        changed(sessionDir).remove(path);
    }

    /** 지금 서 있는 내용이 사람이 손으로 저장한 것인 파일들({@code outputs/} 기준 이름). */
    Set<String> standingByPerson(Path sessionDir) throws IOException {
        Set<String> out = new TreeSet<>();
        for (Map.Entry<String, Saved> e : saved(sessionDir).entrySet()) {
            Path standing = file(sessionDir, e.getKey());
            if (isFile(standing) && e.getValue().version().equals(SessionWorkspaceService.versionOf(standing))) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    private void beforeChange(Path sessionDir, String path, Path standing, boolean same) throws IOException {
        if (same || holds(path) || !changed(sessionDir).add(path) || !isFile(standing)) {
            return;
        }
        try {
            keep(sessionDir, path);
        } catch (IOException | RuntimeException e) {
            changed(sessionDir).remove(path);
            throw e;
        }
    }

    /** 지금 서 있는 {@code path} 를 앞 판으로 남긴다. 마지막으로 남긴 판과 같으면 더하지 않는다. */
    void keep(Path sessionDir, String path) throws IOException {
        Path standing = file(sessionDir, path);
        synchronized (lock(sessionDir)) {
            Place place = Place.of(sessionDir, path);
            SortedMap<Integer, Path> kept = place.kept();
            if (!kept.isEmpty() && Files.mismatch(kept.get(kept.lastKey()), standing) < 0) {
                return;
            }
            Path target = place.next(sessionDir, kept);
            Files.copy(standing, target, LinkOption.NOFOLLOW_LINKS, StandardCopyOption.COPY_ATTRIBUTES);
            trim(place);
        }
    }

    /** 다른 곳에 있던 {@code path} 의 내용을 앞 판으로 남긴다. 이미 남긴 어느 판과 같으면 더하지 않는다. @return 새로 남겼는가 */
    boolean keep(Path sessionDir, String path, FileBody body) throws IOException {
        synchronized (lock(sessionDir)) {
            Place place = Place.of(sessionDir, path);
            SortedMap<Integer, Path> kept = place.kept();
            for (Path version : kept.values()) {
                if (body.sameAs(version)) {
                    return false;
                }
            }
            SessionWorkspaceService.writeNoFollow(place.next(sessionDir, kept), body);
            trim(place);
            return true;
        }
    }

    private void trim(Place place) throws IOException {
        if (toKeep <= 0) {
            return;
        }
        SortedMap<Integer, Path> kept = place.kept();
        while (kept.size() > toKeep) {
            Files.delete(kept.remove(kept.firstKey()));
        }
    }

    private Set<String> changed(Path sessionDir) {
        return changedInTurn.computeIfAbsent(sessionDir, d -> ConcurrentHashMap.newKeySet());
    }

    private Map<String, Saved> saved(Path sessionDir) {
        return savedByPerson.computeIfAbsent(sessionDir, d -> new ConcurrentHashMap<>());
    }

    /** 이 대화의 파일을 견주고 쓰는 동안 쥔다 — 그 사이 다른 쪽이 쓰면 조용히 덮인다. */
    Object lock(Path sessionDir) {
        return locks.computeIfAbsent(sessionDir, d -> new Object());
    }

    private static Path file(Path sessionDir, String path) {
        return sessionDir.resolve(SessionWorkspaceService.OUTPUT_DIR).resolve(path);
    }

    private static boolean isFile(Path file) {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }

    /** 한 파일의 판들이 서는 자리 — {@code x/y/a.docx} 의 판은 {@code x/earlier versions/y/a (N).docx} 다. */
    private record Place(Path folder, String stem, String ext) {

        static Place of(Path sessionDir, String path) {
            int top = path.indexOf('/');
            int name = path.lastIndexOf('/') + 1;
            int dot = path.lastIndexOf('.');
            String stem = dot > name ? path.substring(name, dot) : path.substring(name);
            String ext = path.substring(name + stem.length());
            String folder = path.substring(0, top + 1) + FOLDER + (name > top + 1 ? "/" + path.substring(top + 1, name - 1) : "");
            while (stem.getBytes(StandardCharsets.UTF_8).length > MAX_STEM_BYTES) {
                stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
            }
            return new Place(file(sessionDir, folder), stem, ext);
        }

        SortedMap<Integer, Path> kept() throws IOException {
            SortedMap<Integer, Path> out = new TreeMap<>();
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
                return out;
            }
            Pattern numbered = Pattern.compile(Pattern.quote(stem) + " \\((\\d{1,9})\\)" + Pattern.quote(ext));
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : (Iterable<Path>) files.filter(EarlierVersions::isFile)::iterator) {
                    Matcher m = numbered.matcher(SessionWorkspaceService.nfc(file.getFileName().toString()));
                    if (m.matches()) {
                        out.put(Integer.parseInt(m.group(1)), file);
                    }
                }
            }
            return out;
        }

        // 빈 번호를 채우지 않는다 — 앞의 판이 지워진 뒤에도 번호가 차례를 말해야 한다.
        Path next(Path sessionDir, SortedMap<Integer, Path> kept) throws IOException {
            SessionWorkspaceService.createDirectoriesNoFollow(sessionDir, folder);
            return folder.resolve(stem + " (" + (kept.isEmpty() ? 1 : kept.lastKey() + 1) + ")" + ext);
        }
    }
}
