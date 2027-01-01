package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 다른 세션의 결과 파일을 한 대화의 {@code outputs/} 에 놓는다. 같은 세션이 같은 이름을 다시 내면 새 판이 그 자리를 차지하고 앞 판은
 * 남는다({@link EarlierVersions}).
 *
 * <p>불변식: 자리를 바꾸는 것은 그 세션이 놓은 그대로인 파일뿐이다. 다른 세션의 것, 이 대화에서 고친 것, 누가 놓았는지 모르는 것은
 * 건드리지 않고 {@code name (2).ext} 로 비켜 놓는다.
 */
public final class BroughtResults {

    private static final int MAX_SAME_NAME = 1000;

    // 결과를 놓는 쪽과 볼륨을 맞추는 쪽이 저마다 이 객체를 만든다 — 한 대화의 파일과 기록은 함께 바뀌어야 한다.
    private static final Map<Path, Object> LOCKS = new ConcurrentHashMap<>();

    private final Workspace files;

    public BroughtResults(Workspace files) {
        this.files = files;
    }

    /** 세션 하나가 낸 이름 하나. */
    private record Source(String sessionId, String name) {}

    /** 그것이 놓인 자리와 놓을 때의 내용. {@code replaced} 면 그 자리에 앞 판이 있었다. */
    private record Place(String target, String sha256, boolean replaced) {}

    /**
     * @param folder 놓을 폴더({@code outputs/} 기준)
     * @param name   그 세션의 {@code outputs/} 기준 이름
     * @return 놓인 파일의 이름 — {@code outputs/...}
     * @throws IllegalArgumentException 상한 초과, 쓸 수 없는 이름
     */
    public String bring(String userId, String chatId, String fromSession, String folder, String name, FileBody body)
            throws IOException {
        files.requireWithinLimit(name, body);
        Path dir = files.directory(userId, chatId);
        synchronized (lock(dir)) {
            return bringInto(dir.resolve(SessionWorkspaceService.BROUGHT), userId, chatId, fromSession, folder, name, body);
        }
    }

    /**
     * 새 판이 앞 판을 밀어내고 놓인 그대로 서 있는 파일 — 이름은 {@code outputs/...}. 다른 곳에 남은 이 이름의 사본은 앞 판일 수 있어
     * 이것을 덮으면 안 된다.
     */
    public Set<String> replacements(String userId, String chatId) throws IOException {
        Path dir = files.directory(userId, chatId);
        Set<String> out = new HashSet<>();
        synchronized (lock(dir)) {
            for (Place place : read(dir.resolve(SessionWorkspaceService.BROUGHT)).values()) {
                Optional<Path> standing = place.replaced() ? files.resolveOutput(userId, chatId, place.target())
                        : Optional.empty();
                if (standing.isPresent() && sha256(FileBody.of(standing.get())).equals(place.sha256())) {
                    out.add(SessionWorkspaceService.OUTPUT_DIR + "/" + place.target());
                }
            }
        }
        return out;
    }

    /**
     * {@link #replacements} 의 파일 {@code name} 과 다른 사본의 내용을 앞 판으로 남긴다. 이미 남은 판과 같으면 더하지 않는다.
     *
     * @throws IllegalArgumentException 상한 초과
     */
    public void keepEarlier(String userId, String chatId, String name, FileBody body) throws IOException {
        synchronized (lock(files.directory(userId, chatId))) {
            files.keepVersion(userId, chatId, name, body);
        }
    }

    private static Object lock(Path dir) {
        return LOCKS.computeIfAbsent(dir, d -> new Object());
    }

    private String bringInto(Path record, String userId, String chatId, String fromSession, String folder, String name,
                             FileBody body) throws IOException {
        Map<Source, Place> places = read(record);
        Source source = new Source(fromSession, SessionWorkspaceService.outputPath(name));

        Place own = places.get(source);
        if (own != null) {
            Optional<Path> standing = files.resolveOutput(userId, chatId, own.target());
            boolean untouched = standing.isPresent() && sha256(FileBody.of(standing.get())).equals(own.sha256());
            boolean same = standing.isPresent() && body.sameAs(standing.get());
            if (untouched || same) {
                if (!same) {
                    // 앞 판을 옮기지 않고 먼저 베낀다 — 그 사이에 죽어도 자리가 비지 않는다.
                    files.keepVersion(userId, chatId, own.target());
                    files.write(userId, chatId, own.target(), body);
                }
                // 파일을 쓰고 기록하기 전에 죽었으면 다시 전할 때 여기서 기록이 따라온다.
                if (!same || !untouched) {
                    places.put(source, new Place(own.target(), sha256(body), true));
                    write(record, places);
                }
                return SessionWorkspaceService.OUTPUT_DIR + "/" + own.target();
            }
        }

        Placed placed = putAside(userId, chatId, SessionWorkspaceService.outputPath(folder + "/" + name), body);
        // 이미 있던 같은 내용은 이 세션이 놓은 것이 아닐 수 있다 — 제 자리로 적지 않는다.
        if (placed.written()) {
            places.put(source, new Place(placed.target(), sha256(body), false));
            write(record, places);
        }
        return SessionWorkspaceService.OUTPUT_DIR + "/" + placed.target();
    }

    private record Placed(String target, boolean written) {}

    // 있는 파일은 덮지 않는다. 같은 내용이 이미 있으면 그것을 쓴다 — 전하다 죽으면 같은 것을 한 번 더 전한다.
    private Placed putAside(String userId, String chatId, String path, FileBody body) throws IOException {
        int dot = path.lastIndexOf('.');
        String stem = dot > path.lastIndexOf('/') + 1 ? path.substring(0, dot) : path;
        String ext = path.substring(stem.length());
        for (int i = 1; i < MAX_SAME_NAME; i++) {
            String target = i == 1 ? path : stem + " (" + i + ")" + ext;
            Optional<Path> there = files.resolveOutput(userId, chatId, target);
            if (there.isEmpty()) {
                files.write(userId, chatId, target, body);
                return new Placed(target, true);
            }
            if (body.sameAs(there.get())) {
                return new Placed(target, false);
            }
        }
        throw new IllegalArgumentException("too many files named " + path);
    }

    // 한 줄에 하나: 세션 \t 그 세션의 이름 \t 놓인 자리 \t 내용의 해시 \t 앞 판이 있었는가. 정리된 이름에는 제어 문자가 없다.
    private static Map<Source, Place> read(Path record) throws IOException {
        Map<Source, Place> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)) {
            return out;
        }
        for (String line : Files.readAllLines(record, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            if (f.length == 5) {
                out.put(new Source(f[0], f[1]), new Place(f[2], f[3], Boolean.parseBoolean(f[4])));
            }
        }
        return out;
    }

    private static void write(Path record, Map<Source, Place> places) throws IOException {
        StringBuilder text = new StringBuilder();
        places.forEach((source, place) -> text.append(source.sessionId()).append('\t').append(source.name()).append('\t')
                .append(place.target()).append('\t').append(place.sha256()).append('\t')
                .append(place.replaced()).append('\n'));
        SessionWorkspaceService.writeNoFollow(record, text.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(FileBody body) throws IOException {
        try (InputStream in = body.open()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] chunk = new byte[64 * 1024];
            for (int n; (n = in.read(chunk)) != -1; ) {
                digest.update(chunk, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
