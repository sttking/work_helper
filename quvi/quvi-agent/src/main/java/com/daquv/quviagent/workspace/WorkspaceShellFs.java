package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import com.daquv.quviagent.workspace.shell.ShellFs;
import com.daquv.quviagent.workspace.shell.ShellFsException;

/**
 * 셸이 보는 한 session 의 작업 공간. 읽기는 session 디렉토리 전부(올린 파일·뽑은 글·만든 파일), 쓰기·옮기기·지우기는
 * {@value SessionWorkspaceService#OUTPUT_DIR}/ 아래뿐이다 — 사람이 올린 원본과 그것에서 뽑은 글은 agent 가 바꾸지 못한다.
 *
 * <p>링크는 따라가지 않는다 — 링크인 조각이 있으면 없는 것으로 본다({@link SessionWorkspaceService} 와 같은 약속).
 */
public final class WorkspaceShellFs implements ShellFs {

    private static final String OUT = SessionWorkspaceService.OUTPUT_DIR;

    private final SessionWorkspaceService workspace;
    private final String userId;
    private final String sessionId;
    private final Path sessionDir;

    WorkspaceShellFs(SessionWorkspaceService workspace, String userId, String sessionId, Path sessionDir) {
        this.workspace = workspace;
        this.userId = userId;
        this.sessionId = sessionId;
        this.sessionDir = sessionDir;
    }

    @Override
    public boolean exists(String path) {
        return find(path) != null;
    }

    @Override
    public boolean isDirectory(String path) {
        Path p = find(path);
        return p != null && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public List<String> children(String dir) throws IOException {
        Path d = find(dir);
        if (d == null || !Files.isDirectory(d, LinkOption.NOFOLLOW_LINKS)) {
            throw new ShellFsException("'" + dir + "' is not a folder");
        }
        try (Stream<Path> list = Files.list(d)) {
            return list.filter(p -> !Files.isSymbolicLink(p) && !SessionWorkspaceService.isInternal(sessionDir, p))
                    .map(p -> SessionWorkspaceService.nfc(p.getFileName().toString()))
                    .sorted()
                    .toList();
        }
    }

    @Override
    public byte[] read(String path) throws IOException {
        Path p = existingFile(path);
        long max = workspace.maxFileBytes();
        if (max > 0 && Files.size(p) > max) {
            throw new ShellFsException("'" + path + "' is " + Files.size(p) + " bytes — a command here reads at most " + max);
        }
        SessionWorkspaceService.touch(sessionDir);
        return Files.readAllBytes(p);
    }

    @Override
    public long size(String path) throws IOException {
        Path p = existing(path);
        return Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) ? 0 : Files.size(p);
    }

    @Override
    public Instant modified(String path) throws IOException {
        return Files.getLastModifiedTime(existing(path), LinkOption.NOFOLLOW_LINKS).toInstant();
    }

    @Override
    public void write(String path, byte[] bytes) throws IOException {
        Path target = writable(path);
        long max = workspace.maxFileBytes();
        if (max > 0 && bytes.length > max) {
            throw new ShellFsException("'" + path + "' would be " + bytes.length + " bytes — a file here holds at most " + max);
        }
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new ShellFsException("'" + path + "' is a folder");
        }
        SessionWorkspaceService.createDirectoriesNoFollow(sessionDir, target.getParent());
        synchronized (workspace.versions().lock(sessionDir)) {
            workspace.versions().beforeWrite(sessionDir, inOutputs(target), FileBody.of(bytes));
            SessionWorkspaceService.writeNoFollow(target, bytes);
        }
        SessionWorkspaceService.touch(sessionDir);
    }

    @Override
    public void mkdirs(String dir) throws IOException {
        SessionWorkspaceService.createDirectoriesNoFollow(sessionDir, writable(dir));
    }

    @Override
    public void move(String from, String to) throws IOException {
        Path source = writable(from);
        if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new ShellFsException("'" + from + "' does not exist");
        }
        Path target = writable(to);
        SessionWorkspaceService.createDirectoriesNoFollow(sessionDir, target.getParent());
        workspace.versions().beforeMove(sessionDir, inOutputs(source), inOutputs(target));
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS);
        SessionWorkspaceService.touch(sessionDir);
    }

    @Override
    public void delete(String path) throws IOException {
        Path target = writable(path);
        if (target.equals(sessionDir.resolve(OUT))) {
            throw new ShellFsException("outputs/ itself stays — remove the files in it");
        }
        Files.delete(target);
        SessionWorkspaceService.touch(sessionDir);
    }

    // 셸이 넘긴 경로는 이미 정규화돼 있다 — 여기서는 NFC 로 저장된 이름에 맞추고, 링크·session 밖을 없는 것으로 본다.
    private Path find(String path) {
        if (path == null || path.isEmpty()) return sessionDir;
        Path candidate = sessionDir.resolve(path).normalize();
        if (!candidate.startsWith(sessionDir)) return null;
        if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            candidate = SessionWorkspaceService.matchIgnoringNormalization(sessionDir, sessionDir.relativize(candidate));
        }
        if (candidate == null || Files.isSymbolicLink(candidate) || SessionWorkspaceService.isInternal(sessionDir, candidate)
                || !workspace.insideSession(userId, sessionId, candidate)) {
            return null;
        }
        return candidate;
    }

    private Path existing(String path) throws IOException {
        Path p = find(path);
        if (p == null) throw new ShellFsException("'" + path + "' does not exist");
        return p;
    }

    private Path existingFile(String path) throws IOException {
        Path p = existing(path);
        if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) throw new ShellFsException("'" + path + "' is a folder");
        return p;
    }

    private String inOutputs(Path file) {
        return sessionDir.resolve(OUT).relativize(file).toString();
    }

    private Path writable(String path) throws IOException {
        if (path == null || !(path.equals(OUT) || path.startsWith(OUT + "/"))) {
            throw new ShellFsException("'" + (path == null || path.isEmpty() ? "." : path)
                    + "' is read-only — write under outputs/ (uploaded files and the text extracted from them stay as they are)");
        }
        if (path.chars().anyMatch(Character::isISOControl)) {
            throw new ShellFsException("a file name cannot hold control characters");
        }
        Path p = sessionDir.resolve(SessionWorkspaceService.nfc(path)).normalize();
        if (!p.startsWith(sessionDir.resolve(OUT))) {
            throw new ShellFsException("'" + path + "' is outside outputs/");
        }
        for (Path q = p; !q.equals(sessionDir); q = q.getParent()) {
            if (Files.isSymbolicLink(q)) throw new ShellFsException("'" + path + "' goes through a link");
        }
        return p;
    }
}
