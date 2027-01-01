package com.daquv.quviagent.workspace;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * 작업 공간에 놓을 한 파일의 내용 — 메모리에 든 것이거나 디스크에 받아 둔 것({@link SessionWorkspaceService#receive}).
 * 상한이 갈린다: 메모리의 것은 작업 공간의 파일 상한, 디스크의 것은 그 종류의 상한까지다.
 */
public final class FileBody {

    private final byte[] bytes;
    private final Path file;
    private final long size;

    private FileBody(byte[] bytes, Path file, long size) {
        this.bytes = bytes;
        this.file = file;
        this.size = size;
    }

    public static FileBody of(byte[] bytes) {
        byte[] body = bytes == null ? new byte[0] : bytes;
        return new FileBody(body, null, body.length);
    }

    public static FileBody of(Path file) throws IOException {
        return new FileBody(null, file, Files.size(file));
    }

    public long size() {
        return size;
    }

    boolean onDisk() {
        return file != null;
    }

    InputStream open() throws IOException {
        return file == null ? new ByteArrayInputStream(bytes) : Files.newInputStream(file);
    }

    /** {@code other} 의 내용이 이것과 같은가. */
    public boolean sameAs(Path other) throws IOException {
        if (Files.size(other) != size) {
            return false;
        }
        return file == null ? Arrays.equals(Files.readAllBytes(other), bytes) : Files.mismatch(file, other) < 0;
    }
}
