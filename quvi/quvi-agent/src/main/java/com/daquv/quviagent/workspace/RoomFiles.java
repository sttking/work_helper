package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.store.RoomRetention;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람의 방에 보낸 파일의 바이트 — 작업 공간의 거처 아래 {@code +rooms/{방}/{파일 id}/{이름}}.
 *
 * <p>{@code +} 는 사용자 디렉토리의 이름이 될 수 없는 글자라 누구의 작업 공간과도 겹치지 않는다. 수명은 활동이 아니라 그 말이다 — 작업
 * 공간의 보존 정리는 이 자리를 건너뛰고, 지우는 쪽은 회수와 방의 보관 정리다. 누가 열 수 있는지는 부르는 쪽이 본다.
 */
@Slf4j
@Component
public class RoomFiles implements RoomRetention.FileBytes {

    static final String DIR = "+rooms";

    private final SessionWorkspaceService workspace;

    public RoomFiles(SessionWorkspaceService workspace) {
        this.workspace = workspace;
    }

    public boolean isActive() {
        return workspace.isActive();
    }

    /**
     * @param name {@link SessionWorkspaceService#sanitizeName} 을 거친 이름
     * @throws IllegalArgumentException 상한 초과
     */
    public void put(String roomId, String fileId, String name, FileBody body) throws IOException {
        workspace.requireWithinLimit(name, body);
        Path dir = createDir(roomId, fileId);
        try {
            SessionWorkspaceService.writeNoFollow(dir.resolve(name), body);
        } catch (IOException e) {
            delete(roomId, fileId);
            throw e;
        }
    }

    public Optional<Path> find(String roomId, String fileId, String name) {
        if (!isActive()) {
            return Optional.empty();
        }
        Path file = dir(roomId, fileId).resolve(name);
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Optional.of(file) : Optional.empty();
    }

    /** 지우지 못하면 log 만 남긴다. */
    @Override
    public void delete(String roomId, String fileId) {
        if (!isActive()) {
            return;
        }
        Path dir = dir(roomId, fileId);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            SessionWorkspaceService.deleteTree(dir);
        } catch (IOException e) {
            log.warn("room file {} could not be deleted: {}", fileId, e.toString());
        }
    }

    // 방과 파일의 id 는 이 서버가 지은 것이라 경로에 그대로 쓴다.
    private Path dir(String roomId, String fileId) {
        return workspace.root().resolve(DIR).resolve(roomId).resolve(fileId);
    }

    // 샌드박스의 계정도 작업 공간의 볼륨을 본다 — 방의 자리는 이 프로세스의 계정에게만 연다.
    private Path createDir(String roomId, String fileId) throws IOException {
        Path base = workspace.root().resolve(DIR);
        if (!Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectory(base, PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(base);
            } catch (FileAlreadyExistsException raced) {
                log.debug("another request made the room file folder first");
            }
        }
        Path dir = base.resolve(roomId).resolve(fileId);
        SessionWorkspaceService.createDirectoriesNoFollow(base, dir);
        return dir;
    }
}
