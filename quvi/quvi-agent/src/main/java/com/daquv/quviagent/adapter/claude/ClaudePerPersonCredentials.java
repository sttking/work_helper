package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;

/**
 * {@code perPerson} — 사람마다 자기 계정의 설정 디렉토리 하나. 대화는 그 대화를 연 사람의 디렉토리에서 돈다.
 * 디렉토리 이름은 사람 id 의 해시라 이름에 사람이 드러나지 않고, 사람이 처음 쓸 때 만든다(소유자만 드나든다).
 */
public final class ClaudePerPersonCredentials implements CredentialSource {

    private final Path root;

    public ClaudePerPersonCredentials(Path root) {
        if (root == null) {
            throw new IllegalArgumentException("root 가 필요하다");
        }
        this.root = root;
    }

    @Override
    public Lease acquire(String owner, String sessionId) {
        if (owner == null || owner.isBlank()) {
            throw new IllegalStateException("perPerson 은 대화 소유자가 있어야 임대를 준다");
        }
        Path dir = root.resolve(directoryName(owner));
        try {
            if (!Files.isDirectory(dir)) {
                Files.createDirectories(root);
                Files.createDirectory(dir);
                try {
                    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
                } catch (UnsupportedOperationException notPosix) {
                    // 권한 비트가 없는 파일 시스템 — 그 시스템의 기본을 따른다
                }
            }
        } catch (FileAlreadyExistsException raced) {
            // 같은 사람의 다른 대화가 방금 만들었다
        } catch (IOException e) {
            throw new UncheckedIOException("사람별 디렉토리를 만들지 못했다", e);
        }
        return new ClaudeLease.ConfigDir(dir);
    }

    static String directoryName(String owner) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(owner.strip().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
