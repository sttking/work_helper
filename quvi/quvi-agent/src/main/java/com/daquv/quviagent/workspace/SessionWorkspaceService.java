package com.daquv.quviagent.workspace;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;

/**
 * {@link Workspace} 의 단계 0 구현 — 올린 파일과 agent 가 만든 파일이 같이 사는 VM 로컬 디렉토리.
 *
 * <p>거처는 {@code {root}/{userId}/{sessionId}/}. 기동 때 비우는 scratch 와 같은 자리에 두면 작업 공간이 재시작마다
 * 사라지므로 따로 둔다.
 *
 * <p><b>수명은 session 이 아니라 활동이다.</b> 마지막 활동(올리기·읽기·쓰기) 뒤 {@link RetentionDays} 가 지나면
 * 파일만 지운다 — 대화 본문은 저장소에 남는다. 지워진 파일을 읽으려는 호출은 "없다" 를 명시로 받는다.
 *
 * <p>이름은 올린 사람이 준 것에서 경로 구분자·{@code ..}·제어 문자를 걷고 NFC 로 맞춘 것이다 — 이 서비스가 파일을 여는 유일한
 * 열쇠라 여기서만 지키면 된다. 열기는 {@link #resolve} 가 session 디렉토리 아래임을 확인한다. 눈에 같은 한글도 코드포인트가
 * 다를 수 있어(맥은 NFD 로 올린다) 리눅스 파일시스템은 둘을 다른 이름으로 본다 — 그래서 저장도 목록도 NFC 로 내고,
 * 열 때는 NFC 로 같은 이름이면 같은 파일로 본다.
 *
 * <p>agent 샌드박스가 있는 배포에서는 이 디렉토리가 sidecar 와 함께 마운트한 볼륨이고, agent 의 명령이 그 안에서 계정별
 * uid 로 돈다. 그래서 링크는 따라가지 않는다 — 명령이 남긴 링크를 이 JVM 이 열면 이 컨테이너의 파일이 나간다.
 *
 * <p>zip 은 올릴 때 풀어 안의 파일이 {@code {zip이름}/...} 로 선다. 항목 수·전체 크기·항목당 크기에 상한을 두고
 * 상한에서 멈춘다(zip 폭탄). zip 안의 zip 은 풀지 않는다.
 */
@Service
public class SessionWorkspaceService implements Workspace {

    /** 마지막 활동 뒤 파일을 며칠 두는가. 0 이면 지우지 않는다. 정리할 때마다 묻는다. */
    public interface RetentionDays {
        int days();
    }

    private static final Logger log = LoggerFactory.getLogger(SessionWorkspaceService.class);

    private static final Charset MS949 = Charset.forName("MS949");
    private static final String TOUCH = ".touched";
    // 작업 계획은 이제 저장소에 있다 — 그 전에 이 이름으로 남은 파일이 보존 기간 동안 목록에 서지 않게만 거른다.
    private static final String PLAN = ".plan.json";
    // 올린 문서·표에서 뽑은 글이 어느 원본에서 왔는지의 기록({@link WorkspaceExtracts}).
    static final String EXTRACTS = ".extracts";
    // 다른 세션이 놓은 결과 파일이 어느 세션의 것인지의 기록({@link BroughtResults}).
    static final String BROUGHT = ".brought";
    // 올린 zip 이 어느 폴더에 풀렸는지의 기록({@link UnpackedZips}).
    static final String UNPACKED = ".unpacked";
    // 받는 중인 파일의 자리 — 거처 아래 사용자 디렉토리들 곁이다. 다 받기 전에는 어느 대화의 것도 아니다.
    private static final String INCOMING = ".incoming";
    // 파일 하나가 한때 차지하는 사본 수 — 작업 공간의 것, 샌드박스로 옮기는 묶음, 샌드박스의 것. 셋이 한 디스크에 서는 배포가 여느 것이다.
    private static final int COPIES = 3;
    // 받는 동안 이만큼마다 남은 공간을 다시 본다.
    private static final long ROOM_CHECK_BYTES = 16L * 1024 * 1024;
    private static final Duration INCOMING_KEPT = Duration.ofDays(1);

    @Value("${quvi.agent.workspace.enabled:true}")
    private boolean enabled;

    /** 비면 비활성. */
    @Value("${quvi.agent.workspace.dir:}")
    private String dir;

    private final RetentionDays retention;

    /** 메모리에 통째로 드는 파일 하나의 상한. 0 이하면 상한이 없다. */
    @Value("${quvi.agent.workspace.max-file-bytes:10485760}")
    private long maxFileBytes;

    private AttachmentCaps caps = AttachmentCaps.NONE;
    private ToLongFunction<Path> usableBytes = SessionWorkspaceService::usable;

    /** {@code outputs/} 의 파일마다 남기는 앞 판의 수. 0 이면 지우지 않는다. */
    @Value("${quvi.agent.workspace.versions-to-keep:0}")
    private int versionsToKeep;

    private Path root;
    private EarlierVersions versions = new EarlierVersions(0);
    private final UnpackedZips unpackedZips = new UnpackedZips();

    public SessionWorkspaceService(RetentionDays retention) {
        this.retention = retention;
    }

    /** 테스트용 — 거처와 상한을 직접 준다. */
    public static SessionWorkspaceService at(Path root, long maxFileBytes, int retentionDays) {
        return at(root, maxFileBytes, () -> retentionDays, 0);
    }

    /** 테스트용 — 정리할 때마다 다시 묻는 보관 일수를 준다. */
    static SessionWorkspaceService at(Path root, long maxFileBytes, RetentionDays retention) {
        return at(root, maxFileBytes, retention, 0);
    }

    /** 테스트용 — 동영상·소리의 상한까지 준다. */
    public static SessionWorkspaceService withMediaLimit(Path root, long maxFileBytes, long maxMediaBytes) {
        SessionWorkspaceService s = at(root, maxFileBytes, () -> 7, 0);
        s.caps = caps(maxFileBytes, maxMediaBytes, 0);
        return s;
    }

    /** 테스트용 — 앞 판의 수까지 준다. */
    static SessionWorkspaceService at(Path root, long maxFileBytes, RetentionDays retention, int versionsToKeep) {
        SessionWorkspaceService s = new SessionWorkspaceService(retention);
        s.enabled = true;
        s.root = root;
        s.maxFileBytes = maxFileBytes;
        s.caps = caps(maxFileBytes, maxFileBytes, 0);
        s.versions = new EarlierVersions(versionsToKeep);
        return s;
    }

    /** 테스트용 — 남겨 둘 공간과, 디스크에 남은 공간을 답하는 것까지 준다. */
    public static SessionWorkspaceService withRoom(Path root, long minFreeBytes, ToLongFunction<Path> usableBytes) {
        SessionWorkspaceService s = at(root, 0, () -> 7, 0);
        s.caps = caps(0, 0, minFreeBytes);
        s.usableBytes = usableBytes;
        return s;
    }

    /** 앞의 셋만 정하고 나머지는 없는 {@link AttachmentCaps}. */
    static AttachmentCaps caps(long maxFileBytes, long maxMediaBytes, long minFreeBytes) {
        return new AttachmentCaps.Fixed(maxFileBytes, maxMediaBytes, minFreeBytes, 0, 0, 0);
    }

    @Autowired
    void attachmentCaps(AttachmentCaps caps) {
        this.caps = caps;
    }

    @PostConstruct
    void init() throws IOException {
        if (!enabled) {
            log.info("SessionWorkspaceService disabled (quvi.agent.workspace.enabled=false)");
            return;
        }
        if (dir == null || dir.isBlank()) {
            log.warn("SessionWorkspaceService disabled — quvi.agent.workspace.dir is empty");
            return;
        }
        this.versions = new EarlierVersions(versionsToKeep);
        Path resolved = Paths.get(dir);
        Files.createDirectories(resolved);
        this.root = resolved;
        log.info("SessionWorkspaceService initialized: dir={}, maxFileBytes={}, versionsToKeep={}",
                resolved, maxFileBytes, versionsToKeep);
    }

    @Override
    public boolean isActive() {
        return enabled && root != null;
    }

    /**
     * 파일을 둔다. 같은 이름이 있으면 {@code name (2).ext} 로 비켜 둔다 — 덮어쓰면 agent 가 앞서 읽은 것과 다른
     * 파일을 같은 이름으로 보게 된다. zip 이면 풀어 안의 파일도 함께 돌려준다(zip 자체도 남는다).
     *
     * @throws IllegalArgumentException 상한 초과, 쓸 수 없는 이름, 열리지 않는 zip — 그때 아무것도 두지 않는다
     */
    @Override
    public List<Entry> put(String userId, String sessionId, String filename, byte[] bytes) throws IOException {
        return put(userId, sessionId, filename, FileBody.of(bytes));
    }

    @Override
    public List<Entry> put(String userId, String sessionId, String filename, FileBody body) throws IOException {
        requireActive();
        requireWithinLimit(filename, body);
        boolean zip = WorkspaceFileKinds.kindOf(sanitizeName(filename)) == WorkspaceFileKinds.Kind.ARCHIVE;
        Charset entryNames = zip ? requireOpenableZip(filename, body) : null;
        Path sessionDir = createSessionDir(userId, sessionId);
        String name = uniqueName(sessionDir, sanitizeName(filename));
        Path target = sessionDir.resolve(name);
        try {
            writeNoFollow(target, body);
        } catch (IOException e) {
            Files.deleteIfExists(target);
            throw e;
        }
        List<Entry> out = new ArrayList<>();
        out.add(entryOf(sessionDir, target));
        if (zip) {
            try {
                out.addAll(extractZip(sessionDir, name, body, entryNames));
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(target);
                throw e;
            }
        }
        touch(sessionDir);
        return out;
    }

    /**
     * 사람이 올린 파일 {@code filename} 을 새 내용으로 바꾼다 — 사람이 덮어쓰기를 고른 때만 부른다. 그 이름의 파일이 없으면 새로 둔다.
     * 풀지 않으므로 zip 에는 쓰지 않는다 — {@link #deleteUpload} 로 앞의 것을 풀린 폴더째 지우고 {@link #put} 한다.
     *
     * @throws IllegalArgumentException 상한 초과
     */
    public Entry replaceUpload(String userId, String sessionId, String filename, FileBody body) throws IOException {
        requireActive();
        requireWithinLimit(filename, body);
        String name = sanitizeName(filename);
        Path sessionDir = createSessionDir(userId, sessionId);
        Path target = resolve(userId, sessionId, name).orElse(sessionDir.resolve(name));
        writeNoFollow(target, body);
        touch(sessionDir);
        return entryOf(sessionDir, target);
    }

    /**
     * {@link #put} 인데 같은 이름·같은 내용의 파일이 이미 있으면 두지 않는다 — chat 은 대화에 붙은 첨부를 turn 마다 다시 보내서,
     * 그대로 두면 turn 마다 {@code name (2).ext} 가 쌓인다. 이름은 같고 내용이 다르면 새 파일로 둔다.
     *
     * @return 새로 둔 항목들, 이미 있으면 빈 목록
     */
    @Override
    public List<Entry> putIfNew(String userId, String sessionId, String filename, byte[] bytes) throws IOException {
        requireActive();
        byte[] body = bytes == null ? new byte[0] : bytes;
        Path sessionDir = sessionDir(userId, sessionId);
        if (Files.isDirectory(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
            String name = sanitizeName(filename);
            NumberedName numbered = NumberedName.of(name);
            try (Stream<Path> top = Files.list(sessionDir)) {
                for (Path p : (Iterable<Path>) top.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))::iterator) {
                    String n = nfc(p.getFileName().toString());
                    boolean sameName = n.equals(name) || numbered.isNumbered(n);
                    if (sameName && insideSession(userId, sessionId, p) && Files.size(p) == body.length && Arrays.equals(Files.readAllBytes(p), body)) {
                        return List.of();
                    }
                }
            }
        }
        return put(userId, sessionId, filename, body);
    }

    /**
     * agent 가 만든 파일 — {@value #OUTPUT_DIR}/ 아래에 둔다. 같은 이름이면 덮어쓰고(agent 는 자기 산출물을 고쳐 쓴다)
     * 앞 판을 남긴다({@link EarlierVersions}). 올린 파일과 폴더가 갈려 있어 agent 가 사람의 원본을 덮지 못한다.
     *
     * @return 그 파일의 항목 — 이름은 {@code outputs/...}
     * @throws IllegalArgumentException 상한 초과
     */
    @Override
    public Entry write(String userId, String sessionId, String filename, byte[] bytes) throws IOException {
        return writeUnder(OUTPUT_DIR, userId, sessionId, filename, FileBody.of(bytes));
    }

    @Override
    public Entry write(String userId, String sessionId, String filename, FileBody body) throws IOException {
        return writeUnder(OUTPUT_DIR, userId, sessionId, filename, body);
    }

    @Override
    public Entry writeResult(String userId, String sessionId, String filename, byte[] bytes) throws IOException {
        return writeUnder(RESULT_DIR, userId, sessionId, sanitizeName(filename), FileBody.of(bytes));
    }

    private Entry writeUnder(String folder, String userId, String sessionId, String filename, FileBody body)
            throws IOException {
        requireActive();
        requireWithinLimit(filename, body);
        Path sessionDir = createSessionDir(userId, sessionId);
        Path target = sessionDir.resolve(folder).resolve(outputPath(filename));
        createDirectoriesNoFollow(sessionDir, target.getParent());
        synchronized (versions.lock(sessionDir)) {
            if (OUTPUT_DIR.equals(folder)) {
                versions.beforeWrite(sessionDir, outputPath(filename), body);
            }
            writeNoFollow(target, body);
        }
        touch(sessionDir);
        return entryOf(sessionDir, target);
    }

    /**
     * 서 있는 파일을 읽어 고친 것을 그 자리에 둔다({@link #write}) — 읽고 쓰는 사이에 사람이 저장한 것을 덮지 않는다.
     *
     * @param change 서 있는 내용(없으면 null)을 받아 둘 내용을 준다. 던지면 아무것도 바뀌지 않는다
     */
    public Entry rewrite(String userId, String sessionId, String filename, UnaryOperator<byte[]> change) throws IOException {
        requireActive();
        Path sessionDir = createSessionDir(userId, sessionId);
        synchronized (versions.lock(sessionDir)) {
            Optional<Path> standing = resolve(userId, sessionId, OUTPUT_DIR + "/" + outputPath(filename));
            return write(userId, sessionId, filename, change.apply(standing.isPresent() ? readWhole(standing.get()) : null));
        }
    }

    /** 사람이 읽은 뒤에 파일이 바뀌어 저장하지 않았다 — 다시 읽어 합쳐야 한다. */
    public static final class ChangedSinceRead extends RuntimeException {
        ChangedSinceRead(String name) {
            super(name + " was changed after it was read");
        }
    }

    /**
     * 사람이 화면에서 고친 파일을 둔다. 결과 파일은 제자리에서 바뀌고 앞 판이 남는다({@link EarlierVersions}). 올린 파일은 그대로 두고 고친
     * 것을 {@value #OUTPUT_DIR}/ 에 새로 둔다 — 그 이름이 이미 있으면 비켜 둔다. 그 사이 지워진 결과 파일은 다시 생긴다.
     *
     * @param read 고치기 시작한 판의 {@link #versionOf}
     * @return 둔 자리 — 올린 파일이면 준 이름과 다르다
     * @throws ChangedSinceRead 그 판이 아니다
     * @throws IllegalArgumentException 상한 초과, 쓸 수 없는 이름, 앞 판이거나 없는 첨부
     */
    public Entry saveEdited(String userId, String sessionId, String name, String read, FileBody body) throws IOException {
        requireActive();
        requireWithinLimit(name, body);
        String given = nfc(name == null ? "" : name);
        boolean result = given.startsWith(OUTPUT_DIR + "/");
        if (result && EarlierVersions.holds(outputPath(given))) {
            throw new IllegalArgumentException("an earlier version is not changed: " + name);
        }
        Path sessionDir = createSessionDir(userId, sessionId);
        synchronized (versions.lock(sessionDir)) {
            Optional<Path> standing = resolve(userId, sessionId, given);
            if (standing.isPresent() && !versionOf(standing.get()).equals(read)) {
                throw new ChangedSinceRead(name);
            }
            if (standing.isEmpty() && !result) {
                throw new IllegalArgumentException("no such file: " + name);
            }
            Path outputs = sessionDir.resolve(OUTPUT_DIR);
            createDirectoriesNoFollow(sessionDir, outputs);
            String path = result ? outputPath(given) : uniqueName(outputs, sanitizeName(given));
            Path target = outputs.resolve(path);
            createDirectoriesNoFollow(sessionDir, target.getParent());
            versions.beforePersonWrite(sessionDir, path, body);
            writeNoFollow(target, body);
            versions.afterPersonWrite(sessionDir, path);
            touch(sessionDir);
            return entryOf(sessionDir, target);
        }
    }

    /** 파일의 내용이 바뀌면 달라지는 값. */
    public static String versionOf(Path file) throws IOException {
        return Files.size(file) + "-" + Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis();
    }

    /** 방금 둔 파일의 {@link #versionOf(Path)}. */
    public static String versionOf(Entry entry) {
        return entry.sizeBytes() + "-" + entry.modifiedAt().toEpochMilli();
    }

    @Override
    public Set<String> editedByPerson(String userId, String sessionId) throws IOException {
        Path sessionDir = existingSessionDir(userId, sessionId);
        return sessionDir == null ? Set.of() : versions.standingByPerson(sessionDir);
    }

    /** 사람이 손으로 고친 결과 파일을 모델에게 알리는 문장, 없으면 빈 글. */
    public static String editedByPersonNotice(Collection<String> names) {
        return names.isEmpty() ? "" : "The person edited these files by hand in the Canvas, so they are not as you wrote them: "
                + names.stream().map(n -> OUTPUT_DIR + "/" + n).collect(Collectors.joining(", "))
                + ". Read them again before you use or change them, and keep what the person did.";
    }

    @Override
    public void turnBegins(String userId, String sessionId) {
        if (isActive() && userId != null && sessionId != null) {
            versions.turnBegins(sessionDir(userId, sessionId));
        }
    }

    @Override
    public void keepVersion(String userId, String sessionId, String name) throws IOException {
        requireActive();
        versions.keep(createSessionDir(userId, sessionId), outputPath(name));
    }

    @Override
    public boolean keepVersion(String userId, String sessionId, String name, FileBody body) throws IOException {
        requireActive();
        requireWithinLimit(name, body);
        return versions.keep(createSessionDir(userId, sessionId), outputPath(name), body);
    }

    EarlierVersions versions() {
        return versions;
    }

    /**
     * 여러 파일을 한 번에 둘 때 쓰기 전에 모두 재 본다 — {@link #put}·{@link #write} 가 던지는 것과 같은 거절이다.
     *
     * @throws IllegalArgumentException 상한 초과
     */
    @Override
    public void requireWithinLimit(String filename, byte[] bytes) {
        requireWithinLimit(filename, FileBody.of(bytes));
    }

    @Override
    public void requireWithinLimit(String filename, FileBody body) {
        long max = body.onDisk() ? maxFileBytes(filename) : maxFileBytes;
        if (max > 0 && body.size() > max) {
            throw new IllegalArgumentException("file too large: " + filename + " (" + body.size() + " bytes, max " + max + ")");
        }
    }

    /**
     * 흘러드는 내용을 디스크에 받는다 — 큰 파일이 메모리에 통째로 서지 않게. 받은 자리는 부른 쪽이 지운다.
     *
     * @param max 이만큼을 넘으면 거기서 멈춘다 — 그때 받은 파일은 {@code max} 보다 크다. 0 이하면 끝까지 받는다
     */
    @Override
    public Path receive(InputStream in, long max) throws IOException {
        return receive(in, max, false);
    }

    /**
     * {@link #receive(InputStream, long)} 인데 디스크에 남겨 둘 공간이 모자라면 받다가도 그만둔다 — 받던 것은 남지 않는다.
     *
     * @throws NoRoomException 디스크에 자리가 없다
     */
    public Path receiveKeepingRoom(InputStream in, long max) throws IOException {
        return receive(in, max, true);
    }

    private Path receive(InputStream in, long max, boolean keepRoom) throws IOException {
        requireActive();
        Path file = incomingDir().resolve(UUID.randomUUID().toString());
        try (OutputStream out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            byte[] chunk = new byte[64 * 1024];
            long total = 0;
            long checked = 0;
            int n;
            while ((max <= 0 || total <= max) && (n = in.read(chunk)) != -1) {
                out.write(chunk, 0, n);
                total += n;
                if (keepRoom && total - checked >= ROOM_CHECK_BYTES) {
                    checked = total;
                    // 받은 만큼은 이미 디스크에서 빠졌다 — 나머지 사본이 더 들어가는지를 본다.
                    requireRoom(total / COPIES * (COPIES - 1));
                }
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file);
            throw e;
        }
        return file;
    }

    /**
     * {@value #OUTPUT_DIR}/ 아래의 파일 하나 — 이름은 {@code outputs/...} 꼴이든 그 아래 상대 경로든 된다.
     * 올린 파일은 여기서 찾지 않는다(agent 가 고치거나 지울 수 있는 것은 자기 산출물뿐이다).
     *
     * @throws IllegalArgumentException 쓸 수 없는 경로(.. 등)
     */
    @Override
    public Optional<Path> resolveOutput(String userId, String sessionId, String name) {
        return resolve(userId, sessionId, OUTPUT_DIR + "/" + outputPath(name));
    }

    /**
     * {@link #resolveOutput} 의 파일을 {@code newName} 으로 옮긴다(이름 바꾸기 포함). 도착 자리에 이미 파일이 있으면
     * 덮지 않고 거절한다 — 쓰기는 덮어쓰지만 옮기기는 지우는 일이 아니다. 비게 된 폴더는 걷는다.
     *
     * @throws IllegalArgumentException 도착 자리에 이미 있음, 쓸 수 없는 경로
     * @throws NoSuchFileException 옮길 파일이 없음
     */
    public Entry move(String userId, String sessionId, String name, String newName) throws IOException {
        requireActive();
        Path source = resolveOutput(userId, sessionId, name)
                .orElseThrow(() -> new NoSuchFileException(name));
        Path sessionDir = sessionDir(userId, sessionId);
        if (Files.isSymbolicLink(sessionDir)) {
            throw new IOException("refusing to follow a link in the workspace: " + sessionDir);
        }
        Path target = sessionDir.resolve(OUTPUT_DIR).resolve(outputPath(newName));
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("'" + newName + "' already exists — delete it first or pick another name");
        }
        createDirectoriesNoFollow(sessionDir, target.getParent());
        Files.move(source, target, LinkOption.NOFOLLOW_LINKS);
        pruneEmptyFolders(source.getParent(), sessionDir.resolve(OUTPUT_DIR));
        touch(sessionDir);
        return entryOf(sessionDir, target);
    }

    /**
     * 사람이 올린 파일 하나를 지운다 — 작업 공간 맨 위의 파일만이고 {@value #OUTPUT_DIR}/ 아래(agent 가 만든 것)와 안의 파일은
     * 이 길로 지우지 못한다. zip 이면 풀린 폴더도 지운다. 없으면 false.
     *
     * @throws IllegalArgumentException 올린 파일의 이름이 아니다
     */
    public boolean deleteUpload(String userId, String sessionId, String name) throws IOException {
        requireActive();
        if (name == null || name.isBlank() || name.contains("/") || name.contains("\\") || name.startsWith(".")) {
            throw new IllegalArgumentException("not the name of an uploaded file");
        }
        Optional<Path> file = resolve(userId, sessionId, name);
        if (file.isEmpty()) {
            return false;
        }
        Path sessionDir = sessionDir(userId, sessionId);
        Files.delete(file.get());
        Optional<UnpackedZips.Unpacked> unpacked = unpackedZips.remove(sessionDir, nfc(name));
        if (unpacked.isPresent()) {
            Path folder = sessionDir.resolve(unpacked.get().folder());
            if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
                deleteTree(folder);
            }
        }
        touch(sessionDir);
        return true;
    }

    @Override
    public Set<String> partlyUnpacked(String userId, String sessionId) throws IOException {
        Path sessionDir = existingSessionDir(userId, sessionId);
        return sessionDir == null ? Set.of() : unpackedZips.partly(sessionDir);
    }

    /** 다 풀리지 않은 zip 을 모델에게 알리는 문장, 없으면 빈 글. */
    public static String partlyUnpackedNotice(Collection<String> zips) {
        return zips.isEmpty() ? "" : "Not every file inside these zip files was unpacked, because of the limits on their number "
                + "and size or a name that cannot be used: " + String.join(", ", zips)
                + ". Tell the person so when the answer depends on what the zip holds.";
    }

    /** {@link #resolveOutput} 의 파일을 지운다. 비게 된 폴더는 걷는다. 없으면 false. */
    @Override
    public boolean delete(String userId, String sessionId, String name) throws IOException {
        requireActive();
        Optional<Path> file = resolveOutput(userId, sessionId, name);
        if (file.isEmpty()) {
            return false;
        }
        Path sessionDir = sessionDir(userId, sessionId);
        Files.delete(file.get());
        pruneEmptyFolders(file.get().getParent(), sessionDir.resolve(OUTPUT_DIR));
        touch(sessionDir);
        return true;
    }

    /**
     * 칩이 가리키던 바로 그 파일 — 이름·크기·수정 시각(ms)이 칩과 같을 때만. 같은 이름으로 다시 쓰면 앞 칩은 더 이상
     * 내려받아지지 않는다(앞 turn 의 칩이 뒤 turn 이 쓴 내용을 내주지 않게).
     */
    @Override
    public Optional<Path> resolveExact(String userId, String sessionId, String name, long sizeBytes, long modifiedAtMs)
            throws IOException {
        Optional<Path> p = resolve(userId, sessionId, name);
        if (p.isEmpty()) return Optional.empty();
        if (Files.size(p.get()) != sizeBytes
                || Files.getLastModifiedTime(p.get()).toMillis() != modifiedAtMs) {
            return Optional.empty();
        }
        return p;
    }

    /** session 의 파일 전부(풀린 zip 안의 것 포함), 이름순. 작업 공간이 없거나 session 디렉토리가 없으면 빈 목록. */
    @Override
    public List<Entry> list(String userId, String sessionId) throws IOException {
        if (!isActive() || userId == null || sessionId == null) return List.of();
        Path sessionDir = sessionDir(userId, sessionId);
        if (!Files.isDirectory(sessionDir, LinkOption.NOFOLLOW_LINKS)) return List.of();
        List<Entry> out = new ArrayList<>();
        // 깊이를 묶지 않는다 — 풀린 zip 은 제 경로대로 놓여(최상위 폴더 하나만 있어도 두 단 아래가 빠졌다) 셸 목록에서
        // 사라지면 이름으로만 읽힌다. walk 는 링크를 따라가지 않고, zip 은 풀 때 항목 수·크기로 이미 묶인다.
        try (Stream<Path> walk = Files.walk(sessionDir)) {
            walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .filter(p -> !isInternal(sessionDir, p))
                    .sorted(Comparator.comparing(p -> sessionDir.relativize(p).toString()))
                    .forEach(p -> {
                        try {
                            out.add(entryOf(sessionDir, p));
                        } catch (IOException e) {
                            log.debug("workspace list skip {}: {}", p, e.toString());
                        }
                    });
        }
        return out;
    }

    /**
     * 셸({@code Bash})이 보는 이 session 의 작업 공간 — 디렉토리가 없으면 만든다. 읽기는 session 전부, 쓰기는
     * {@value #OUTPUT_DIR}/ 아래뿐이다.
     */
    @Override
    public WorkspaceShellFs open(String userId, String sessionId) throws IOException {
        requireActive();
        return new WorkspaceShellFs(this, userId, sessionId, createSessionDir(userId, sessionId));
    }

    @Override
    public Path directory(String userId, String sessionId) throws IOException {
        requireActive();
        return createSessionDir(userId, sessionId);
    }

    @Override
    public Path root() {
        return isActive() ? root : null;
    }

    /** 이미 있는 session 디렉토리, 없으면 null. */
    Path existingSessionDir(String userId, String sessionId) {
        if (!isActive() || userId == null || sessionId == null) return null;
        Path dir = sessionDir(userId, sessionId);
        return Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) ? dir : null;
    }

    @Override
    public long maxFileBytes() {
        return maxFileBytes;
    }

    @Override
    public long maxFileBytes(String name) {
        // 첨부로 받는 만큼은 작업 공간도 담는다 — 받은 파일을 고친 결과가 받은 것보다 좁은 상한에 걸리지 않게.
        return wider(maxFileBytes, WorkspaceFileKinds.isMedia(name) ? caps.maxMediaBytes() : caps.maxFileBytes());
    }

    @Override
    public byte[] readWhole(Path file) throws IOException {
        long size = Files.size(file);
        if (maxFileBytes > 0 && size > maxFileBytes) {
            throw new IllegalArgumentException("'" + nfc(file.getFileName().toString()) + "' is " + size
                    + " bytes — at most " + maxFileBytes + " can be opened here");
        }
        return Files.readAllBytes(file);
    }

    @Override
    public boolean hasRoomFor(long bytes) {
        return room() >= bytes;
    }

    /** 지금 더 둘 수 있는 가장 큰 파일. 남겨 둘 공간을 정하지 않았으면 끝이 없다({@link Long#MAX_VALUE}). */
    public long room() {
        long floor = caps.minFreeBytes();
        if (floor <= 0 || !isActive()) {
            return Long.MAX_VALUE;
        }
        try {
            return Math.max(0, (usableBytes.applyAsLong(root) - floor) / COPIES);
        } catch (UncheckedIOException e) {
            log.warn("free space of the workspace is not known — taking the file: {}", e.toString());
            return Long.MAX_VALUE;
        }
    }

    private static long usable(Path root) {
        try {
            return Files.getFileStore(root).getUsableSpace();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // 0 이하는 상한이 없다는 뜻이다.
    private static long wider(long a, long b) {
        return a <= 0 || b <= 0 ? 0 : Math.max(a, b);
    }

    // 작업 공간 맨 위의 기록 파일 — 사람이 올린 것도 agent 가 만든 것도 아니라 목록과 셸에 서지 않는다.
    static boolean isInternal(Path sessionDir, Path file) {
        if (!sessionDir.equals(file.getParent())) return false;
        String n = file.getFileName().toString();
        return TOUCH.equals(n) || PLAN.equals(n) || EXTRACTS.equals(n) || BROUGHT.equals(n) || UNPACKED.equals(n);
    }

    /** 이름으로 파일을 찾는다. session 디렉토리 밖을 가리키는 이름(.. 등)은 없는 것으로 본다. */
    @Override
    public Optional<Path> resolve(String userId, String sessionId, String name) {
        if (!isActive() || userId == null || sessionId == null || name == null || name.isBlank()) {
            return Optional.empty();
        }
        Path sessionDir = sessionDir(userId, sessionId).normalize();
        Path candidate = sessionDir.resolve(name.replace('\\', '/')).normalize();
        if (!candidate.startsWith(sessionDir) || candidate.equals(sessionDir)) {
            return Optional.empty();
        }
        if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
            candidate = matchIgnoringNormalization(sessionDir, sessionDir.relativize(candidate));
        }
        if (candidate == null || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS) || !insideSession(userId, sessionId, candidate)) {
            return Optional.empty();
        }
        try {
            touch(sessionDir);
        } catch (IOException ignored) {
            // 활동 표시는 best-effort
        }
        return Optional.of(candidate);
    }

    public Optional<Entry> entry(String userId, String sessionId, String name) throws IOException {
        Optional<Path> p = resolve(userId, sessionId, name);
        if (p.isEmpty()) return Optional.empty();
        return Optional.of(entryOf(sessionDir(userId, sessionId).normalize(), p.get()));
    }

    /**
     * 파일 tool 이 실패 결과에 실을 이유 — 거처의 절대 경로({@code {root}/{userId}/{sessionId}/…})는 싣지 않는다. 그 글은
     * 모델·console·MCP client 에 그대로 보인다. 예외 전체는 부르는 쪽이 log 에 남긴다.
     */
    @Override
    public String failureReason(Throwable e) {
        Throwable t = e instanceof UncheckedIOException && e.getCause() != null ? e.getCause() : e;
        // FileSystemException 의 message 는 절대 경로가 앞에 선다(AccessDeniedException 은 경로뿐이다) — reason 만 쓴다.
        String reason = t instanceof FileSystemException fse ? fse.getReason() : t.getMessage();
        if (reason == null || reason.isBlank()) {
            return t.getClass().getSimpleName();
        }
        // 이 class 가 던지는 IOException 과 POI 같은 라이브러리의 글도 경로를 싣는다 — 거처 아래 경로는 통째로 가린다.
        return root == null ? reason
                : reason.replaceAll(Pattern.quote(root.toAbsolutePath().toString()) + "[^\\s'\":]*", "(workspace)");
    }

    @Override
    public void used(String userId, String sessionId) {
        Path sessionDir = existingSessionDir(userId, sessionId);
        if (sessionDir == null) return;
        try {
            touch(sessionDir);
        } catch (IOException e) {
            log.warn("workspace use of session {} could not be recorded: {}", sessionId, e.toString());
        }
    }

    /** 지운 session 의 파일 — 이 VM 의 것만 지운다. 다른 instance 에 남은 것은 {@link #sweepExpired} 가 받는다. */
    @Override
    public void deleteSession(String userId, String sessionId) {
        if (!isActive() || sessionId == null) return;
        Path dir = sessionDir(userId, sessionId);
        versions.forget(dir);
        if (!Files.isDirectory(dir)) return;
        try {
            deleteTree(dir);
        } catch (IOException e) {
            log.warn("workspace delete failed for session {}: {}", sessionId, e.toString());
        }
    }

    /** 마지막 활동 뒤 retention 이 지난 session 디렉토리를 지운다. 대화 본문은 건드리지 않는다. */
    @Scheduled(fixedDelayString = "${quvi.agent.workspace.cleanup-interval-ms:3600000}")
    @Override
    public void sweepExpired() {
        if (!isActive()) return;
        sweepIncoming();
        int days = retention.days();
        if (days <= 0) return;
        Instant cutoff = Instant.now().minus(Duration.ofDays(days));
        int removed = 0;
        try (Stream<Path> users = Files.list(root)) {
            for (Path user : (Iterable<Path>) users::iterator) {
                // 방에 보낸 파일은 말의 수명을(RoomFiles), 로고는 설정을(BrandingFiles) 따른다 — 활동으로 지우지 않는다.
                String owner = user.getFileName().toString();
                if (!Files.isDirectory(user) || RoomFiles.DIR.equals(owner) || BrandingFiles.DIR.equals(owner)) continue;
                try (Stream<Path> sessions = Files.list(user)) {
                    for (Path session : (Iterable<Path>) sessions::iterator) {
                        if (!Files.isDirectory(session)) continue;
                        // 한 디렉토리의 실패(그 사이 지워짐, 샌드박스 계정 소유라 못 읽음)가 나머지 정리를 막지 않게 — 그것만 건너뛴다.
                        try {
                            if (lastActivity(session).isBefore(cutoff)) {
                                deleteTree(session);
                                versions.forget(session);
                                removed++;
                            }
                        } catch (IOException | UncheckedIOException e) {
                            log.warn("workspace sweep skipped {}: {}", session.getFileName(), e.toString());
                        }
                    }
                } catch (IOException | UncheckedIOException e) {
                    log.warn("workspace sweep skipped {}: {}", user.getFileName(), e.toString());
                }
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("workspace sweep failed: {}", e.toString());
        }
        if (removed > 0) log.info("workspace sweep: removed {} session dirs idle for more than {} days", removed, days);
    }

    // 받다가 프로세스가 죽어 남은 것 — 같은 거처를 쓰는 다른 인스턴스가 지금 받고 있을 수 있어 오래된 것만 지운다.
    private void sweepIncoming() {
        Path dir = root.resolve(INCOMING);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
        Instant cutoff = Instant.now().minus(INCOMING_KEPT);
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                if (Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff)) {
                    Files.deleteIfExists(file);
                }
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("workspace sweep of unfinished files failed: {}", e.toString());
        }
    }

    // ─── internal ───

    /** @throws NoRoomException {@link #hasRoomFor} 가 아니다 */
    public void requireRoom(long bytes) {
        if (!hasRoomFor(bytes)) {
            log.warn("attachment of {} bytes refused: the disk keeps {} bytes free", bytes, caps.minFreeBytes());
            throw new NoRoomException();
        }
    }

    private void requireActive() {
        if (!isActive()) {
            throw new IllegalStateException("The file workspace is off in this deployment");
        }
    }

    private Path sessionDir(String userId, String sessionId) {
        return root.resolve(sanitizeSegment(userId)).resolve(sanitizeSegment(sessionId));
    }

    // 사용자 디렉토리는 남에게 닫아 만든다 — 올린 파일이 같은 VM 의 다른 OS 계정에 보이지 않게.
    private Path createSessionDir(String userId, String sessionId) throws IOException {
        Path userDir = root.resolve(sanitizeSegment(userId));
        if (!Files.isDirectory(userDir)) {
            try {
                Files.createDirectories(userDir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxrwx---")));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(userDir);
            }
        }
        Path sessionDir = userDir.resolve(sanitizeSegment(sessionId));
        createDirectoriesNoFollow(root, sessionDir);
        return sessionDir;
    }

    // 어느 사용자의 것인지 정해지기 전의 파일도 사용자 디렉토리처럼 남에게 닫아 둔다.
    private Path incomingDir() throws IOException {
        Path dir = root.resolve(INCOMING);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(dir);
            } catch (FileAlreadyExistsException raced) {
                if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                    throw raced;
                }
            }
        }
        return dir;
    }

    // 쓰기는 링크를 따라가지 않는다 — session 디렉토리의 주인은 샌드박스의 계정 uid 라 그 명령이 어느 조각이든 링크로 바꿔칠 수
    // 있고, 따라가면 이 JVM 의 권한으로 거처 밖에 쓴다. 읽기(resolve)가 링크를 따라가지 않는 것과 같은 약속이다.
    static void createDirectoriesNoFollow(Path base, Path dir) throws IOException {
        Path relative = base.relativize(dir);
        if (relative.startsWith("..")) {
            throw new IOException("refusing to create a folder outside the workspace: " + dir);
        }
        Path current = base;
        for (Path segment : relative) {
            if (segment.toString().isEmpty()) continue;
            current = current.resolve(segment.toString());
            if (Files.isSymbolicLink(current)) {
                throw new IOException("refusing to follow a link in the workspace: " + current);
            }
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(current);
            } else if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("not a folder: " + current);
            }
        }
    }

    static void writeNoFollow(Path target, byte[] bytes) throws IOException {
        writeNoFollow(target, FileBody.of(bytes));
    }

    // 받아 둔 파일도 옮기지 않고 베낀다 — 옮기면 받은 자리의 권한이 따라와 샌드박스의 계정이 못 읽을 수 있다.
    static void writeNoFollow(Path target, FileBody body) throws IOException {
        if (Files.isSymbolicLink(target.getParent())) {
            throw new IOException("refusing to follow a link in the workspace: " + target.getParent());
        }
        try (InputStream in = body.open(); OutputStream out = openNoFollow(target)) {
            in.transferTo(out);
        }
    }

    private static OutputStream openNoFollow(Path target) throws IOException {
        return Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
    }

    // 경로의 어느 조각이 링크여도 실제 자리가 이 호출의 session 디렉토리 밖이면 없는 것으로 본다. 거처 아래이기만 하면 되는 게
    // 아니다 — 중간 조각의 링크(outputs/x -> ../../{다른 사용자}/{session})는 거처 안을 가리키는데, 링크를 만드는 샌드박스 명령은
    // 그 대상을 열 권한이 없어도 되고 따라가는 쪽은 이 JVM 이라 남의 session 을 연다. 사용자·session 조각 자체도 링크로 바꿔칠 수
    // 있어 session 디렉토리의 실제 자리가 거처/사용자/session 그대로인지도 본다.
    boolean insideSession(String userId, String sessionId, Path candidate) {
        try {
            Path sessionReal = root.toRealPath().resolve(sanitizeSegment(userId)).resolve(sanitizeSegment(sessionId));
            return sessionDir(userId, sessionId).toRealPath().equals(sessionReal)
                    && candidate.toRealPath().startsWith(sessionReal);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 그대로는 없는 이름을, 조각마다 NFC 로 같은 이름의 항목으로 찾아 준다 — 분해형(NFD)으로 이미 저장된 파일과, 모델이 되돌려
     * 준 이름의 정규형이 저장 이름과 다른 경우. 못 찾으면 null.
     */
    static Path matchIgnoringNormalization(Path base, Path relative) {
        Path current = base;
        for (Path segment : relative) {
            Path next = current.resolve(segment.toString());
            if (!Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
                String wanted = nfc(segment.toString());
                try (Stream<Path> children = Files.list(current)) {
                    next = children.filter(c -> nfc(c.getFileName().toString()).equals(wanted)).findFirst().orElse(null);
                } catch (IOException e) {
                    return null;
                }
                if (next == null) return null;
            }
            current = next;
        }
        return current;
    }

    static String nfc(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC);
    }

    // 이 이름이 사용자 디렉토리의 정체성이다 — 글자를 '_' 로 접기만 하면 서로 다른 id 가 한 폴더를 나눠 쓴다. 접힌 id 에만
    // 원본의 해시를 붙여 갈라 놓는다. 이미 안전한 id 는 그대로라 기존 폴더가 이어진다.
    private static String sanitizeSegment(String s) {
        String in = s == null ? "" : s;
        String t = in.replaceAll("[^A-Za-z0-9._@-]", "_");
        if (t.isEmpty() || t.equals(".") || t.equals("..")) t = "_";
        return t.equals(in) ? t : t + "-" + shortHash(in);
    }

    private static String shortHash(String s) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 올린 사람이 준 이름 → 디스크 이름. NFC 로 맞추고, 경로는 마지막 조각만, 제어 문자·구분자는 걷고, 숨김 점으로 시작하면 앞에
     * 밑줄을 둔다. 빈 이름은 {@code file}.
     */
    public static String sanitizeName(String filename) {
        String s = filename == null ? "" : nfc(filename);
        s = s.replace('\\', '/');
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        s = s.replaceAll("[\\p{Cntrl}]", "").strip();
        if (s.isEmpty() || s.equals(".") || s.equals("..")) s = "file";
        if (s.startsWith(".")) s = "_" + s;
        if (s.length() > 180) {
            String ext = WorkspaceFileKinds.extensionOf(s);
            s = s.substring(0, 160) + (ext.isEmpty() ? "" : "." + ext);
        }
        return s;
    }

    /**
     * agent 가 준 이름 → {@value #OUTPUT_DIR}/ 아래 상대 경로. 앞의 {@code outputs/} 는 한 번 걷고(셸이 보인 이름을 그대로
     * 줘도 되게), 조각마다 {@link #sanitizeName} 을 건다.
     *
     * @throws IllegalArgumentException {@code ..} 가 있거나, 이름이 비었다
     */
    public static String outputPath(String name) {
        List<String> parts = new ArrayList<>();
        for (String seg : (name == null ? "" : name).replace('\\', '/').split("/")) {
            if (seg.isBlank() || seg.equals(".")) continue;
            if (seg.equals("..")) throw new IllegalArgumentException("'..' is not allowed in a file name");
            parts.add(seg);
        }
        if (parts.size() > 1 && parts.get(0).equals(OUTPUT_DIR)) parts.remove(0);
        if (parts.isEmpty()) throw new IllegalArgumentException("file name is empty");
        return parts.stream().map(SessionWorkspaceService::sanitizeName).collect(Collectors.joining("/"));
    }

    static void pruneEmptyFolders(Path folder, Path stop) throws IOException {
        for (Path p = folder; p != null && !p.equals(stop) && p.startsWith(stop); p = p.getParent()) {
            try (Stream<Path> children = Files.list(p)) {
                if (children.findAny().isPresent()) return;
            }
            Files.delete(p);
        }
    }

    private static String uniqueName(Path dir, String name) {
        if (!Files.exists(dir.resolve(name))) return name;
        NumberedName numbered = NumberedName.of(name);
        for (int i = 2; i < 1000; i++) {
            String candidate = numbered.nth(i);
            if (!Files.exists(dir.resolve(candidate))) return candidate;
        }
        throw new IllegalArgumentException("too many files named " + name);
    }

    // uniqueName 이 매기는 이름과 putIfNew 가 알아보는 이름은 한 규칙이어야 한다 — 한쪽만 바뀌면 putIfNew 가 번호 붙은 사본을
    // 못 알아봐 같은 첨부가 turn 마다 다시 쌓인다.
    private record NumberedName(String stem, String ext) {
        static NumberedName of(String name) {
            int dot = name.lastIndexOf('.');
            return dot > 0 ? new NumberedName(name.substring(0, dot), name.substring(dot)) : new NumberedName(name, "");
        }

        String nth(int i) {
            return stem + " (" + i + ")" + ext;
        }

        boolean isNumbered(String candidate) {
            return candidate.startsWith(stem + " (") && candidate.endsWith(")" + ext);
        }
    }

    // 푸는 폴더도 올린 파일 이름처럼 비켜 둔다 — 있는 폴더에 풀면 앞서 올린 원본을 덮고, outputs.zip 이 agent 의 쓰기 자리에
    // 풀리면 원본이 agent 가 만든 파일로 칩에 오르고 agent 가 그것을 덮어쓴다.
    private static String unpackFolderName(Path sessionDir, String zipName) {
        String base = zipName.substring(0, zipName.length() - 4);
        for (int i = 1; i < 1000; i++) {
            String candidate = i == 1 ? base : base + " (" + i + ")";
            if (mayUnpackInto(candidate) && !Files.exists(sessionDir.resolve(candidate), LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("too many folders named " + base);
    }

    static boolean mayUnpackInto(String folder) {
        return folder.equals(sanitizeName(folder)) && !folder.equals(OUTPUT_DIR) && !folder.equals(RESULT_DIR);
    }

    /**
     * zip 을 쓰기 전에 끝까지 열어 본다 — 암호가 걸렸거나 깨진 것을 두면 풀다 만 파일이 온전한 것처럼 남는다.
     *
     * @return 항목 이름의 문자 집합
     * @throws IllegalArgumentException 열리지 않는다
     */
    public Charset requireOpenableZip(String zipName, FileBody body) throws IOException {
        // ZipInputStream 은 zip 이 아닌 바이트를 빈 zip 으로 읽는다.
        try (InputStream in = body.open()) {
            if (!Arrays.equals(in.readNBytes(2), new byte[] {'P', 'K'})) {
                throw cannotOpen(zipName);
            }
        }
        // UTF-8 플래그 없이 만든 한국어 Windows zip 의 이름은 MS949 다.
        for (Charset names : List.of(StandardCharsets.UTF_8, MS949)) {
            try {
                unpackZip(null, null, zipName, body, names, new ArrayList<>());
                return names;
            } catch (NoRoomException e) {
                throw e;
            } catch (IllegalArgumentException | ZipException | EOFException e) {
                log.debug("zip {} did not open with {} names: {}", zipName, names, e.toString());
            }
        }
        throw cannotOpen(zipName);
    }

    private static IllegalArgumentException cannotOpen(String zipName) {
        return new IllegalArgumentException("The zip file cannot be opened — it is locked with a password, broken, or not a zip: "
                + zipName);
    }

    private List<Entry> extractZip(Path sessionDir, String zipName, FileBody body, Charset entryNames) throws IOException {
        Path outDir = sessionDir.resolve(unpackFolderName(sessionDir, zipName)).normalize();
        if (!outDir.startsWith(sessionDir)) {
            return List.of();
        }
        createDirectoriesNoFollow(sessionDir, outDir);
        List<Entry> out = new ArrayList<>();
        try {
            boolean partly = unpackZip(sessionDir, outDir, zipName, body, entryNames, out);
            unpackedZips.add(sessionDir, zipName, new UnpackedZips.Unpacked(sessionDir.relativize(outDir).toString(), partly));
        } catch (IOException | RuntimeException e) {
            deleteTree(outDir);
            throw e;
        }
        return out;
    }

    /**
     * @param outDir null 이면 쓰지 않고 읽어 보기만 한다
     * @return 상한이나 쓸 수 없는 이름 때문에 빠진 파일이 있다
     */
    private boolean unpackZip(Path sessionDir, Path outDir, String zipName, FileBody body, Charset nameCharset,
                              List<Entry> out) throws IOException {
        long maxEntries = caps.maxZipEntries();
        long maxTotal = caps.maxZipBytes();
        boolean partly = false;
        long total = 0;
        int count = 0;
        try (ZipInputStream zin = new ZipInputStream(body.open(), nameCharset)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                if (maxEntries > 0 && ++count > maxEntries) {
                    log.warn("zip {}: more than {} entries — rest skipped", zipName, maxEntries);
                    partly = true;
                    break;
                }
                Path target = outDir == null ? null : safeZipTarget(outDir, e.getName());
                if (outDir != null && target == null) {
                    log.warn("zip {}: entry '{}' escapes the folder — skipped", zipName, e.getName());
                    partly = true;
                    continue;
                }
                long max = maxFileBytes(e.getName());
                if (target != null) {
                    createDirectoriesNoFollow(sessionDir, target.getParent());
                }
                long size = inflate(zin, target, max, maxTotal <= 0 ? Long.MAX_VALUE : maxTotal - total, total);
                total += size;
                boolean overTotal = maxTotal > 0 && total > maxTotal;
                boolean overFile = max > 0 && size > max;
                if (overTotal || overFile) {
                    partly = true;
                    if (target != null) {
                        Files.deleteIfExists(target);
                    }
                    if (overTotal) {
                        log.warn("zip {}: inflated size over {} bytes — rest skipped", zipName, maxTotal);
                        break;
                    }
                    log.warn("zip {}: entry '{}' over {} bytes — skipped", zipName, e.getName(), max);
                    continue;
                }
                if (target != null) {
                    out.add(entryOf(sessionDir, target));
                }
            }
        }
        return partly;
    }

    /**
     * 항목 하나를 디스크로 푼다 — 메모리에 통째로 세우지 않는다. {@code max} 를 넘은 항목도 다음 항목을 찾으려면 끝까지 풀어야 하고, 그
     * 바이트도 세어야 {@code budget} 이 CPU 를 묶는다.
     *
     * @param target null 이면 쓰지 않는다
     * @param before 이 zip 에서 앞서 푼 바이트 — 쓰지 않고 읽어만 볼 때도 다 풀면 디스크가 모자랄 zip 에서 멈춘다
     * @return 푼 바이트. {@code budget} 을 넘으면 거기서 멈춘 것이다
     * @throws NoRoomException 디스크에 자리가 없다
     */
    private long inflate(ZipInputStream in, Path target, long max, long budget, long before) throws IOException {
        byte[] chunk = new byte[64 * 1024];
        long total = 0;
        long checked = 0;
        try (OutputStream out = target == null ? OutputStream.nullOutputStream() : openNoFollow(target)) {
            int n;
            while ((n = in.read(chunk)) != -1) {
                total += n;
                if (total > budget) {
                    return total;
                }
                if (max <= 0 || total <= max) {
                    out.write(chunk, 0, n);
                }
                if ((before + total) / ROOM_CHECK_BYTES > checked) {
                    checked = (before + total) / ROOM_CHECK_BYTES;
                    // 쓰는 중이면 쓴 만큼은 이미 디스크에서 빠졌다.
                    requireRoom(target == null ? before + total : (before + total) / COPIES * (COPIES - 1));
                }
            }
        }
        return total;
    }

    private static Path safeZipTarget(Path outDir, String entryName) {
        if (entryName == null || entryName.isBlank()) return null;
        String cleaned = entryName.replace('\\', '/');
        if (cleaned.startsWith("/")) return null;
        StringBuilder rel = new StringBuilder();
        for (String seg : cleaned.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) return null;
            if (rel.length() > 0) rel.append('/');
            rel.append(sanitizeName(seg));
        }
        if (rel.length() == 0) return null;
        Path target = outDir.resolve(rel.toString()).normalize();
        return target.startsWith(outDir) ? target : null;
    }

    static Entry entryOf(Path sessionDir, Path file) throws IOException {
        String rel = nfc(sessionDir.relativize(file).toString().replace('\\', '/'));
        return new Entry(rel, Files.size(file), WorkspaceFileKinds.kindOf(rel), Files.getLastModifiedTime(file).toInstant());
    }

    static void touch(Path sessionDir) throws IOException {
        Path t = sessionDir.resolve(TOUCH);
        if (!Files.exists(t, LinkOption.NOFOLLOW_LINKS)) {
            writeNoFollow(t, new byte[0]);
        } else {
            Files.getFileAttributeView(t, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                    .setTimes(FileTime.from(Instant.now()), null, null);
        }
    }

    static Instant lastActivity(Path sessionDir) throws IOException {
        Path t = sessionDir.resolve(TOUCH);
        return Files.getLastModifiedTime(Files.exists(t) ? t : sessionDir).toInstant();
    }

    static void deleteTree(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.debug("workspace delete skip {}: {}", p, e.toString());
                }
            });
        }
    }
}
