package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.LongConsumer;

import com.daquv.quviagent.pccall.ShipSends;
import com.daquv.quviagent.words.Words;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.SftpProgressMonitor;

import lombok.extern.slf4j.Slf4j;

/**
 * A package's upload on a kept account's session (RD-I34) — q-play's server-side upload: into the domain's target directory as the
 * target resolves it, taken up again {@link #RESUME_GUARD} behind the end of a cut one only after the part before that point hashes
 * the same on the target, then checked there by its size and its sha256.
 */
@Slf4j
final class KeptShipUpload {

    /** One write request — what the resume point is rounded down to. */
    static final int UPLOAD_CHUNK = 32 * 1024;
    /**
     * A cut upload may have had a window of writes in flight, so what the target holds is not known to be whole up to its length. A
     * resume starts this far behind the end of what is there, and only after the part before it hashed the same on both sides.
     */
    static final long RESUME_GUARD = 8L * 1024 * 1024;

    /** Where the upload went and what was checked. */
    record Uploaded(String remote, long resumedFrom, boolean remoteVerified) {
    }

    /** The stages as they happen, for the call's record. */
    interface Progress {
        void uploading(long resumedFrom);

        void sent(long bytes);

        void verifying();
    }

    private KeptShipUpload() {
    }

    /**
     * Where an upload of {@code size} bytes to a target holding {@code have} bytes of the file (null: none) starts. Nothing there,
     * no more than the guard, or more than the package starts over; otherwise the guard's distance behind the end, rounded down to a
     * chunk — the bytes before it are checked, not trusted.
     */
    static long resumePoint(Long have, long size, long guard, int chunk) {
        if (have == null || have > size || have <= guard) {
            return 0;
        }
        return (have - guard) / chunk * chunk;
    }

    /** The sha256 of the first {@code n} bytes of a local file (hex). */
    static String sha256Prefix(Path file, long n) throws IOException {
        var sha = ShipSends.sha256();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            long left = n;
            while (left > 0) {
                int read = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (read < 0) {
                    break;
                }
                sha.update(buf, 0, read);
                left -= read;
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    static Uploaded upload(KeptSsh.Connection conn, Path file, String dir, String name, long size, String sha256, Progress progress)
            throws IOException, JSchException {
        return upload(conn, file, dir, name, size, sha256, progress, RESUME_GUARD, UPLOAD_CHUNK);
    }

    static Uploaded upload(KeptSsh.Connection conn, Path file, String dir, String name, long size, String sha256, Progress progress,
                           long guard, int chunk) throws IOException, JSchException {
        ChannelSftp f = (ChannelSftp) conn.target().openChannel("sftp");
        try {
            f.connect();
            // SFTP is not a shell: a `~` is the home as sftpPath names it, and the folder is resolved to the target's own absolute path.
            String asked = KeptRemoteRun.sftpPath(dir).replaceFirst("/+$", "");
            asked = asked.isEmpty() ? "/" : asked;
            mkdirs(f, asked);
            String remote = realpath(f, asked).replaceFirst("/+$", "") + "/" + name;
            long from = resumeFrom(conn, f, file, remote, size, guard, chunk);
            progress.uploading(from);
            put(f, file, remote, from, progress);
            progress.verifying();
            long there = stat(f, remote).getSize();
            if (there != size) {
                throw new IOException(Words.say("kept.remoteSize", "there", there, "size", size));
            }
            KeptSsh.ExecOutcome r = KeptSsh.exec(conn.target(), "sha256sum -- " + KeptRemoteRun.shellQuote(remote));
            boolean verified = false;
            if (Integer.valueOf(0).equals(r.exitCode())) {
                String hash = firstWord(r.stdout());
                if (!sha256.equals(hash)) {
                    throw new IOException(Words.say("kept.remoteHash", "hash", hash));
                }
                verified = true;
            } else if (from > 0) {
                // A part taken up is trusted only as far as a hash says: without one at the end the file cannot be called the package.
                throw new IOException(Words.say("kept.resumedUnchecked"));
            }
            return new Uploaded(remote, from, verified);
        } finally {
            f.disconnect();
        }
    }

    // Where this upload begins on the target: a cut one's file is taken up from the guard's distance behind its end after the part
    // before that has the same sha256 on both sides — and from 0 when it does not, or when the target cannot say (no sha256sum).
    private static long resumeFrom(KeptSsh.Connection conn, ChannelSftp f, Path file, String remote, long size, long guard, int chunk)
            throws IOException, JSchException {
        Long have = sizeOrNull(f, remote);
        long from = resumePoint(have, size, guard, chunk);
        if (from == 0) {
            if (have != null) {
                log.info("[ship] upload starts over: the target holds {} of {} bytes, too little or too much to take up", have, size);
            }
            return 0;
        }
        String mine = sha256Prefix(file, from);
        KeptSsh.ExecOutcome r = KeptSsh.exec(conn.target(), "head -c " + from + " -- " + KeptRemoteRun.shellQuote(remote) + " | sha256sum");
        String theirs = Integer.valueOf(0).equals(r.exitCode()) ? firstWord(r.stdout()) : null;
        if (!mine.equals(theirs)) {
            log.warn("[ship] upload starts over: the first {} bytes on the target {}", from,
                    theirs == null ? "could not be checked" : "differ from the package");
            return 0;
        }
        return from;
    }

    // From 0 the target's file is truncated; from anywhere else it is cut back to the checked part and written on from there.
    private static void put(ChannelSftp f, Path file, String remote, long from, Progress progress) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            if (from > 0) {
                SftpATTRS cut = new SftpATTRS();
                cut.setSIZE(from);
                f.setStat(literal(remote), cut);
            }
            // RESUME skips as many bytes of the input as the target holds and writes on after them, without truncating.
            f._put(in, remote, new SftpProgressMonitor() {
                private long done = from;

                @Override
                public void init(int op, String src, String dest, long max) {
                }

                @Override
                public boolean count(long count) {
                    done += count;
                    progress.sent(done);
                    return true;
                }

                @Override
                public void end() {
                }
            }, from == 0 ? ChannelSftp.OVERWRITE : ChannelSftp.RESUME);
        } catch (SftpException e) {
            throw new IOException(Words.say("kept.uploadError", "error", e.getMessage()), e);
        }
    }

    private static void mkdirs(ChannelSftp f, String dir) throws IOException {
        String at = dir.startsWith("/") ? "" : ".";
        for (String part : dir.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            at = at + "/" + part;
            if (sizeOrNull(f, at) != null) {
                continue;
            }
            try {
                f.mkdir(literal(at));
            } catch (SftpException e) {
                throw new IOException("mkdir " + at + ": " + e.getMessage(), e);
            }
        }
    }

    private static String realpath(ChannelSftp f, String p) throws IOException {
        try {
            return f.realpath(p);
        } catch (SftpException e) {
            throw new IOException(Words.say("kept.pathError", "error", e.getMessage()), e);
        }
    }

    private static SftpATTRS stat(ChannelSftp f, String p) throws IOException {
        try {
            return f.stat(literal(p));
        } catch (SftpException e) {
            throw new IOException(Words.say("kept.checkError", "error", e.getMessage()), e);
        }
    }

    private static Long sizeOrNull(ChannelSftp f, String p) throws IOException {
        try {
            return f.stat(literal(p)).getSize();
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                return null;
            }
            throw new IOException(p + ": " + e.getMessage(), e);
        }
    }

    private static String firstWord(String out) {
        String t = out == null ? "" : out.strip();
        int space = t.indexOf(' ');
        return (space < 0 ? t : t.substring(0, space)).toLowerCase(Locale.ROOT);
    }

    // JSch reads '*' and '?' in a path as a pattern for stat, setStat and mkdir; escaped, the path is the one named.
    private static String literal(String p) {
        return p.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?");
    }
}
