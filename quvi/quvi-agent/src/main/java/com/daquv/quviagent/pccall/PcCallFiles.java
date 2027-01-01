package com.daquv.quviagent.pccall;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The file a remote server call carries — a pushed one until the call is over, a pulled one until the sandbox's command collects
 * it (RD-A15) — in this process's own scratch directory, never in the database (DL-I14).
 *
 * <p>Contract: the directory is this process's alone, made at start and removed at stop; another instance, or this one after a
 * restart, holds none of these files. A file is read and written whole, at most {@link PcCalls#FILE_MAX_BYTES}, but one of the
 * person's PC, which comes in parts and is handed over as it stands on the disk.
 */
@Slf4j
@Component
public class PcCallFiles {

    /** Which way a file goes: from the sandbox to the server, or from the server to the sandbox. */
    public enum Way {
        PUSH, PULL;

        String suffix() {
            return this == PUSH ? ".push" : ".pull";
        }
    }

    /** One file held now. */
    public record Held(String callId, Way way) {
    }

    private static final Pattern ID = Pattern.compile("[0-9a-f]{8,64}");

    private final Path dir;

    public PcCallFiles() {
        try {
            Path made;
            try {
                made = Files.createTempDirectory("quring-pc-call-files-", PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rwx------")));
            } catch (UnsupportedOperationException e) {
                made = Files.createTempDirectory("quring-pc-call-files-");
            }
            this.dir = made;
        } catch (IOException e) {
            throw new UncheckedIOException("the scratch directory for PC call files could not be made", e);
        }
    }

    /** Writes the whole file; an earlier one of the same call and way is replaced. */
    public void put(String callId, Way way, byte[] bytes) throws IOException {
        if (!ID.matcher(callId).matches()) {
            throw new IllegalArgumentException("not a call id");
        }
        Path target = path(callId, way);
        Path part = dir.resolve(callId + way.suffix() + ".part");
        Files.write(part, bytes);
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** A copy of {@code source} as it stands now, for a call that is not made yet: {@link #put(String, Way, Path)} takes it over. */
    public Path copy(Path source) throws IOException {
        Path copy = Files.createTempFile(dir, "copy-", ".part");
        try {
            return Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(copy);
            throw e;
        }
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), sha));
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Takes over a file {@link #copy} made. */
    public void put(String callId, Way way, Path copy) throws IOException {
        if (!ID.matcher(callId).matches() || !dir.equals(copy.getParent())) {
            throw new IllegalArgumentException("not a call id, or not a copy held here");
        }
        Files.move(copy, path(callId, way), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Adds a part to the file the call brings in.
     *
     * @return where the file ends now — other than {@code offset + bytes.length} when it did not end at {@code offset} and nothing
     *         was added
     */
    public synchronized long append(String callId, long offset, byte[] bytes) throws IOException {
        if (!ID.matcher(callId).matches()) {
            throw new IllegalArgumentException("not a call id");
        }
        Path target = path(callId, Way.PULL);
        long held = Files.exists(target) ? Files.size(target) : 0;
        if (offset != held) {
            return held;
        }
        try (FileChannel out = FileChannel.open(target, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            try {
                ByteBuffer left = ByteBuffer.wrap(bytes);
                for (long at = held; left.hasRemaining();) {
                    at += out.write(left, at);
                }
            } catch (IOException e) {
                out.truncate(held);
                throw e;
            }
        }
        return held + bytes.length;
    }

    /** The file, or empty when this process holds none for the call. */
    public Optional<Path> find(String callId, Way way) {
        if (!ID.matcher(callId).matches()) {
            return Optional.empty();
        }
        Path p = path(callId, way);
        return Files.isRegularFile(p) ? Optional.of(p) : Optional.empty();
    }

    /** The file's bytes, removed as they are read — empty when this process holds none. */
    public Optional<byte[]> take(String callId, Way way) {
        Optional<Path> p = find(callId, way);
        if (p.isEmpty()) {
            return Optional.empty();
        }
        try {
            byte[] bytes = Files.readAllBytes(p.get());
            delete(callId);
            return Optional.of(bytes);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            log.warn("[pc-call] file of call {} could not be read: {}", callId, e.toString());
            delete(callId);
            return Optional.empty();
        }
    }

    /** Removes what the call holds, either way. Safe to call when there is nothing. */
    public void delete(String callId) {
        if (!ID.matcher(callId).matches()) {
            return;
        }
        for (Way w : Way.values()) {
            try {
                Files.deleteIfExists(path(callId, w));
            } catch (IOException e) {
                log.warn("[pc-call] file of call {} could not be deleted: {}", callId, e.toString());
            }
        }
    }

    /** Every file held now. */
    public List<Held> held() {
        List<Held> out = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                for (Way w : Way.values()) {
                    if (name.endsWith(w.suffix())) {
                        out.add(new Held(name.substring(0, name.length() - w.suffix().length()), w));
                    }
                }
            }
        } catch (IOException e) {
            log.warn("[pc-call] the scratch directory could not be listed: {}", e.toString());
        }
        return out;
    }

    private Path path(String callId, Way way) {
        return dir.resolve(callId + way.suffix());
    }

    @PreDestroy
    void removeAll() {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path f : files) {
                Files.deleteIfExists(f);
            }
            Files.deleteIfExists(dir);
        } catch (IOException e) {
            log.warn("[pc-call] the scratch directory could not be removed: {}", e.toString());
        }
    }
}
