package com.daquv.quvi.service.workspace;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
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
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

/**
 * session 의 파일 작업 공간(콘솔 agent·Orchestrator 가 같이 쓴다) — 올린 파일과 agent 가 만든 파일이 같이 사는 VM 로컬 디렉토리.
 *
 * <p>거처는 {@code {root}/{userId}/{sessionId}/}. 기본 거처는 {@code quvi.attachment-staging.dir} 의 형제
 * {@code quvibot-workspace}.
 *
 * <p><b>수명은 session 이 아니라 활동이다.</b> 마지막 활동(올리기·읽기·쓰기) 뒤 {@code retention-days} 가 지나면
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
@Slf4j
@Service
public class SessionWorkspaceService {

    /** 목록 항목. {@code name} 은 session 디렉토리 기준 상대 경로('/' 구분). */
    public record Entry(String name, long sizeBytes, WorkspaceFileKinds.Kind kind, Instant modifiedAt) {}

    static final int ZIP_MAX_ENTRIES = 200;
    static final long ZIP_MAX_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final Charset MS949 = Charset.forName("MS949");
    private static final String TOUCH = ".touched";
    // 작업 계획은 이제 저장소에 있다 — 그 전에 이 이름으로 남은 파일이 보존 기간 동안 목록에 서지 않게만 거른다.
    private static final String PLAN = ".plan.json";
    // 올린 문서·표에서 뽑은 글이 어느 원본에서 왔는지의 기록({@link WorkspaceExtracts}).
    static final String EXTRACTS = ".extracts";
    /** agent 가 만든 파일의 폴더. */
    public static final String OUTPUT_DIR = "outputs";

    @Value("${quvi.attachment-staging.enabled:true}")
    private boolean enabled;

    /** 비면 스테이징 디렉토리의 형제 {@code quvibot-workspace}. 둘 다 비면 비활성. */
    @Value("${quvi.quvibot.workspace.dir:}")
    private String dir;

    @Value("${quvi.attachment-staging.dir:}")
    private String stagingDir;

    @Value("${quvi.quvibot.workspace.retention-days:7}")
    private int retentionDays;

    /** 파일 하나의 상한 — 첨부 게이트와 같은 값. */
    @Value("${quvi.attachment-staging.max-bytes:10485760}")
    private long maxFileBytes;

    private Path root;

    public SessionWorkspaceService() {}

    /** 테스트용 — 거처와 상한을 직접 준다. */
    public static SessionWorkspaceService at(Path root, long maxFileBytes, int retentionDays) {
        SessionWorkspaceService s = new SessionWorkspaceService();
        s.enabled = true;
        s.root = root;
        s.maxFileBytes = maxFileBytes;
        s.retentionDays = retentionDays;
        return s;
    }

    @PostConstruct
    void init() throws IOException {
        if (!enabled) {
            log.info("SessionWorkspaceService disabled (QUVI_ATTACHMENT_ENABLED=false)");
            return;
        }
        Path resolved = null;
        if (dir != null && !dir.isBlank()) {
            resolved = Paths.get(dir);
        } else if (stagingDir != null && !stagingDir.isBlank()) {
            Path staging = Paths.get(stagingDir).toAbsolutePath();
            resolved = staging.resolveSibling("quvibot-workspace");
        }
        if (resolved == null) {
            log.warn("SessionWorkspaceService disabled — quvi.quvibot.workspace.dir 도 quvi.attachment-staging.dir 도 비어 있다");
            return;
        }
        Files.createDirectories(resolved);
        this.root = resolved;
        log.info("SessionWorkspaceService initialized: dir={}, retentionDays={}, maxFileBytes={}",
                resolved, retentionDays, maxFileBytes);
    }

    public boolean isActive() {
        return enabled && root != null;
    }

    /**
     * 파일을 둔다. 같은 이름이 있으면 {@code name (2).ext} 로 비켜 둔다 — 덮어쓰면 agent 가 앞서 읽은 것과 다른
     * 파일을 같은 이름으로 보게 된다. zip 이면 풀어 안의 파일도 함께 돌려준다(zip 자체도 남는다).
     *
     * @throws IllegalArgumentException 상한 초과, 쓸 수 없는 이름
     */
    public List<Entry> put(String userId, String sessionId, String filename, byte[] bytes) throws IOException {
        requireActive();
        if (bytes == null) bytes = new byte[0];
        requireWithinLimit(filename, bytes);
        Path sessionDir = createSessionDir(userId, sessionId);
        String name = uniqueName(sessionDir, sanitizeName(filename));
        Path target = sessionDir.resolve(name);
        writeNoFollow(target, bytes);
        List<Entry> out = new ArrayList<>();
        out.add(entryOf(sessionDir, target));
        if (WorkspaceFileKinds.kindOf(name) == WorkspaceFileKinds.Kind.ARCHIVE) {
            out.addAll(extractZip(sessionDir, name, bytes));
        }
        touch(sessionDir);
        return out;
    }

    /**
     * {@link #put} 인데 같은 이름·같은 내용의 파일이 이미 있으면 두지 않는다 — chat 은 대화에 붙은 첨부를 turn 마다 다시 보내서,
     * 그대로 두면 turn 마다 {@code name (2).ext} 가 쌓인다. 이름은 같고 내용이 다르면 새 파일로 둔다.
     *
     * @return 새로 둔 항목들, 이미 있으면 빈 목록
     */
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
     * agent 가 만든 파일 — {@value #OUTPUT_DIR}/ 아래에 둔다. 같은 이름이면 덮어쓴다(agent 는 자기 산출물을 고쳐 쓴다).
     * 올린 파일과 폴더가 갈려 있어 agent 가 사람의 원본을 덮지 못한다.
     *
     * @return 그 파일의 항목 — 이름은 {@code outputs/...}
     * @throws IllegalArgumentException 상한 초과
     */
    public Entry write(String userId, String sessionId, String filename, byte[] bytes) throws IOException {
        requireActive();
        if (bytes == null) bytes = new byte[0];
        requireWithinLimit(filename, bytes);
        Path sessionDir = createSessionDir(userId, sessionId);
        Path target = sessionDir.resolve(OUTPUT_DIR).resolve(outputPath(filename));
        createDirectoriesNoFollow(sessionDir, target.getParent());
        writeNoFollow(target, bytes);
        touch(sessionDir);
        return entryOf(sessionDir, target);
    }

    /**
     * 여러 파일을 한 번에 둘 때 쓰기 전에 모두 재 본다 — {@link #put}·{@link #write} 가 던지는 것과 같은 거절이다.
     *
     * @throws IllegalArgumentException 상한 초과
     */
    public void requireWithinLimit(String filename, byte[] bytes) {
        if (maxFileBytes > 0 && bytes.length > maxFileBytes) {
            throw new IllegalArgumentException("file too large: " + filename + " (" + bytes.length + " bytes, max " + maxFileBytes + ")");
        }
    }

    /**
     * {@value #OUTPUT_DIR}/ 아래의 파일 하나 — 이름은 {@code outputs/...} 꼴이든 그 아래 상대 경로든 된다.
     * 올린 파일은 여기서 찾지 않는다(agent 가 고치거나 지울 수 있는 것은 자기 산출물뿐이다).
     *
     * @throws IllegalArgumentException 쓸 수 없는 경로(.. 등)
     */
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

    /** {@link #resolveOutput} 의 파일을 지운다. 비게 된 폴더는 걷는다. 없으면 false. */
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
     * {@code before} 뒤에 agent 가 만들거나 바꾼 파일 — {@value #OUTPUT_DIR}/ 아래에서 이름·크기·수정 시각 중 하나가
     * 달라진 것. turn 이 무엇을 만들었는지는 디렉토리의 내용이 아니라 전후 비교가 말한다(작업 공간에는 앞 turn 의
     * 파일도 있다).
     */
    public static List<Entry> madeSince(List<Entry> before, List<Entry> after) {
        Set<String> seen = new HashSet<>();
        for (Entry e : before) seen.add(fingerprint(e));
        List<Entry> out = new ArrayList<>();
        for (Entry e : after) {
            if (e.name().startsWith(OUTPUT_DIR + "/") && !seen.contains(fingerprint(e))) out.add(e);
        }
        return out;
    }

    /**
     * 칩이 가리키던 바로 그 파일 — 이름·크기·수정 시각(ms)이 칩과 같을 때만. 같은 이름으로 다시 쓰면 앞 칩은 더 이상
     * 내려받아지지 않는다(앞 turn 의 칩이 뒤 turn 이 쓴 내용을 내주지 않게).
     */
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

    private static String fingerprint(Entry e) {
        return e.name() + "|" + e.sizeBytes() + "|" + e.modifiedAt().toEpochMilli();
    }

    /** session 의 파일 전부(풀린 zip 안의 것 포함), 이름순. 작업 공간이 없거나 session 디렉토리가 없으면 빈 목록. */
    public List<Entry> list(String userId, String sessionId) throws IOException {
        if (!isActive() || userId == null || sessionId == null) return List.of();
        Path sessionDir = sessionDir(userId, sessionId);
        if (!Files.isDirectory(sessionDir, LinkOption.NOFOLLOW_LINKS)) return List.of();
        List<Entry> out = new ArrayList<>();
        // 깊이를 묶지 않는다 — 풀린 zip 은 제 경로대로 놓여(최상위 폴더 하나만 있어도 두 단 아래가 빠졌다) 셸·Canvas 목록에서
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
    public WorkspaceShellFs shellFs(String userId, String sessionId) throws IOException {
        requireActive();
        return new WorkspaceShellFs(this, userId, sessionId, createSessionDir(userId, sessionId));
    }

    /** 이미 있는 session 디렉토리, 없으면 null. */
    Path existingSessionDir(String userId, String sessionId) {
        if (!isActive() || userId == null || sessionId == null) return null;
        Path dir = sessionDir(userId, sessionId);
        return Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) ? dir : null;
    }

    long maxFileBytes() {
        return maxFileBytes;
    }

    // 작업 공간 맨 위의 기록 파일 — 사람이 올린 것도 agent 가 만든 것도 아니라 목록과 셸에 서지 않는다.
    static boolean isInternal(Path sessionDir, Path file) {
        if (!sessionDir.equals(file.getParent())) return false;
        String n = file.getFileName().toString();
        return TOUCH.equals(n) || PLAN.equals(n) || EXTRACTS.equals(n);
    }

    /** 이름으로 파일을 찾는다. session 디렉토리 밖을 가리키는 이름(.. 등)은 없는 것으로 본다. */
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

    /** 지운 session 의 파일 — 이 VM 의 것만 지운다. 다른 instance 에 남은 것은 {@link #sweepExpired} 가 받는다. */
    public void deleteSession(String userId, String sessionId) {
        if (!isActive() || sessionId == null) return;
        Path dir = sessionDir(userId, sessionId);
        if (!Files.isDirectory(dir)) return;
        try {
            deleteTree(dir);
        } catch (IOException e) {
            log.warn("workspace delete failed for session {}: {}", sessionId, e.toString());
        }
    }

    /** 마지막 활동 뒤 retention 이 지난 session 디렉토리를 지운다. 대화 본문은 건드리지 않는다. */
    @Scheduled(fixedDelayString = "${quvi.quvibot.workspace.cleanup-interval-ms:3600000}")
    public void sweepExpired() {
        if (!isActive()) return;
        Instant cutoff = Instant.now().minus(Duration.ofDays(Math.max(1, retentionDays)));
        int removed = 0;
        try (Stream<Path> users = Files.list(root)) {
            for (Path user : (Iterable<Path>) users::iterator) {
                if (!Files.isDirectory(user)) continue;
                try (Stream<Path> sessions = Files.list(user)) {
                    for (Path session : (Iterable<Path>) sessions::iterator) {
                        if (!Files.isDirectory(session)) continue;
                        // 한 디렉토리의 실패(그 사이 지워짐, 샌드박스 계정 소유라 못 읽음)가 나머지 정리를 막지 않게 — 그것만 건너뛴다.
                        try {
                            if (lastActivity(session).isBefore(cutoff)) {
                                deleteTree(session);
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
        if (removed > 0) log.info("workspace sweep: removed {} expired session dirs", removed);
    }

    // ─── internal ───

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
        if (Files.isSymbolicLink(target.getParent())) {
            throw new IOException("refusing to follow a link in the workspace: " + target.getParent());
        }
        try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
            out.write(bytes);
        }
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
            if (!candidate.equals(OUTPUT_DIR) && !Files.exists(sessionDir.resolve(candidate), LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("too many folders named " + base);
    }

    private List<Entry> extractZip(Path sessionDir, String zipName, byte[] bytes) throws IOException {
        Path outDir = sessionDir.resolve(unpackFolderName(sessionDir, zipName)).normalize();
        if (!outDir.startsWith(sessionDir)) {
            return List.of();
        }
        createDirectoriesNoFollow(sessionDir, outDir);
        try {
            return unpackZip(sessionDir, outDir, zipName, bytes, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException notUtf8) {
            // UTF-8 플래그 없이 만든 한국어 Windows zip 의 이름은 MS949 — 첫 시도가 일부 풀어 둔 것은 이름이 달라질 수 있어 비우고 다시 푼다.
            deleteTree(outDir);
            createDirectoriesNoFollow(sessionDir, outDir);
            return unpackZip(sessionDir, outDir, zipName, bytes, MS949);
        }
    }

    private List<Entry> unpackZip(Path sessionDir, Path outDir, String zipName, byte[] bytes, Charset nameCharset)
            throws IOException {
        List<Entry> out = new ArrayList<>();
        long total = 0;
        int count = 0;
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(bytes), nameCharset)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                if (++count > ZIP_MAX_ENTRIES) {
                    log.warn("zip {}: more than {} entries — rest skipped", zipName, ZIP_MAX_ENTRIES);
                    break;
                }
                Path target = safeZipTarget(outDir, e.getName());
                if (target == null) {
                    log.warn("zip {}: entry '{}' escapes the folder — skipped", zipName, e.getName());
                    continue;
                }
                Inflated inflated = readBounded(zin, maxFileBytes, ZIP_MAX_TOTAL_BYTES - total);
                total += inflated.size();
                if (total > ZIP_MAX_TOTAL_BYTES) {
                    log.warn("zip {}: inflated size over {} bytes — rest skipped", zipName, ZIP_MAX_TOTAL_BYTES);
                    break;
                }
                byte[] data = inflated.data();
                if (data == null) {
                    log.warn("zip {}: entry '{}' over {} bytes — skipped", zipName, e.getName(), maxFileBytes);
                    continue;
                }
                createDirectoriesNoFollow(sessionDir, target.getParent());
                writeNoFollow(target, data);
                out.add(entryOf(sessionDir, target));
            }
        }
        return out;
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

    /** data 는 항목 상한을 넘으면 null. size 는 푼 바이트 — 버린 항목의 것도 세어 zip 전체 상한이 본다. */
    private record Inflated(byte[] data, long size) {}

    // 항목 상한을 넘은 항목도 다음 항목을 찾으려면 끝까지 풀어야 한다. 그 바이트가 합계에서 빠지면 상한 없이 CPU 를 쓰므로,
    // 남은 합계 예산을 넘는 순간 멈추고 호출자가 zip 전체를 접는다.
    private static Inflated readBounded(ZipInputStream in, long max, long budget) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(chunk)) != -1) {
            total += n;
            if (total > budget) {
                return new Inflated(null, total);
            }
            if (buf != null && max > 0 && total > max) {
                buf = null;
            }
            if (buf != null) {
                buf.write(chunk, 0, n);
            }
        }
        return new Inflated(buf == null ? null : buf.toByteArray(), total);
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

    private static void deleteTree(Path dir) throws IOException {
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
