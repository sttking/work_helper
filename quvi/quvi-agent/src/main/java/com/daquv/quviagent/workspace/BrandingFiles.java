package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 배포의 로고와 favicon 의 바이트 — 작업 공간의 거처 아래 {@code +branding/{이름}}. 누구의 작업 공간도 아니라 보존 정리가 건너뛴다.
 *
 * <p>이름은 부르는 쪽이 지은 것이어야 한다 — 경로에 그대로 쓴다.
 */
@Slf4j
@Component
public class BrandingFiles {

    static final String DIR = "+branding";

    private final SessionWorkspaceService workspace;

    public BrandingFiles(SessionWorkspaceService workspace) {
        this.workspace = workspace;
    }

    public boolean isActive() {
        return workspace.isActive();
    }

    public void put(String name, byte[] bytes) throws IOException {
        SessionWorkspaceService.writeNoFollow(createDir().resolve(name), bytes);
    }

    public Optional<byte[]> read(String name) throws IOException {
        if (!isActive()) {
            return Optional.empty();
        }
        Path file = workspace.root().resolve(DIR).resolve(name);
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Optional.of(Files.readAllBytes(file)) : Optional.empty();
    }

    /** 지우지 못하면 log 만 남긴다. */
    public void delete(String name) {
        if (!isActive()) {
            return;
        }
        try {
            Files.deleteIfExists(workspace.root().resolve(DIR).resolve(name));
        } catch (IOException e) {
            log.warn("branding image {} could not be deleted: {}", name, e.toString());
        }
    }

    // 샌드박스의 계정도 작업 공간의 볼륨을 본다 — 이 자리는 이 프로세스의 계정에게만 연다.
    private Path createDir() throws IOException {
        Path dir = workspace.root().resolve(DIR);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(dir);
            } catch (FileAlreadyExistsException raced) {
                log.debug("another request made the branding folder first");
            }
        }
        return dir;
    }
}
