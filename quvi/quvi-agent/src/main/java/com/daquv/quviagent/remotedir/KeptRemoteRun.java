package com.daquv.quviagent.remotedir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.regex.Pattern;

import com.daquv.quviagent.commandrule.CommandRules;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

/**
 * A remote server call run on a kept account's session — the app's own run of it ({@code remoteRun.ts}) from this side, so the
 * outcome reads the same whichever runs it: {@code remote_exec} sends the agent's command after a {@code cd} into the directory; the
 * file calls keep to the directory as the host resolves it (symbolic links followed) and refuse a path outside it before a byte moves.
 * A pulled file must be a regular file within 20 MB; a pushed one's bytes must be exactly the size the call stated.
 */
final class KeptRemoteRun {

    /** Why a call was refused before it ran — the outcome's error, in the person's words. */
    static final class Refused extends Exception {
        Refused(String message) {
            super(message);
        }
    }

    /** The pushed file's bytes, as quring holds them for the call — null when it no longer does. */
    interface Content {
        byte[] read() throws IOException;
    }

    /** The app's sentence for a command whose channel closed with neither an exit status nor a signal. */
    static String noExitStatus() {
        return Words.say("kept.noExitStatus");
    }

    static String secretHere() {
        return Words.say("kept.secretHere");
    }

    // Control characters (C0 but tab, DEL, C1) — never part of a directory or a path (the app's own rule).
    static final Pattern CONTROL = Pattern.compile("[\\x00-\\x08\\x0a-\\x1f\\x7f-\\x9f]");

    private KeptRemoteRun() {
    }

    static PcCallApi.Result run(KeptSsh.Connection conn, String tool, JsonNode args, Content content)
            throws Refused, IOException, JSchException {
        String dir = location(args.get("dir"), Words.say("kept.directory"));
        if (PcCalls.REMOTE_EXEC.equals(tool)) {
            JsonNode raw = args.get("command");
            if (raw == null || !raw.isTextual()) {
                throw new Refused(Words.say("kept.commandNotText"));
            }
            String command = raw.asText();
            if (command.isBlank()) {
                throw new Refused(Words.say("kept.commandEmpty"));
            }
            if (command.indexOf('\0') >= 0) {
                throw new Refused(Words.say("kept.commandNul"));
            }
            // A slot's value is on the person's PC and never comes here (RD-I24) — refused here too, where it would run.
            JsonNode secrets = args.get("secrets");
            if (secrets != null && secrets.isArray() && !secrets.isEmpty()) {
                throw new Refused(secretHere());
            }
            // The command as the person was asked about it, without the cd line: a directory's name must not decide the terminal.
            KeptSsh.ExecOutcome r = KeptSsh.execCommand(conn, commandInDir(dir, command), CommandRules.runsSudo(command));
            String error = r.signal() != null ? "signal " + r.signal() : r.exitCode() == null ? noExitStatus() : null;
            return new PcCallApi.Result(Integer.valueOf(0).equals(r.exitCode()), r.exitCode(), r.stdout(), r.stderr(), error);
        }
        String path = location(args.get("path"), Words.say("kept.path"));
        if (!PcCalls.REMOTE_PULL.equals(tool) && !PcCalls.REMOTE_PUSH.equals(tool)) {
            throw new Refused(Words.say("kept.unknownTool", "tool", tool));
        }
        Integer size = null;
        if (PcCalls.REMOTE_PUSH.equals(tool)) {
            fileNameOf(path);
            JsonNode s = args.get("size");
            if (s == null || !s.canConvertToInt() || !s.isIntegralNumber() || s.asInt() < 0) {
                throw new Refused(Words.say("kept.badSize", "size", s));
            }
            if (s.asInt() > PcCalls.FILE_MAX_BYTES) {
                throw new Refused(Words.say("kept.fileTooBig", "size", s.asInt(), "max", PcCalls.FILE_MAX_BYTES));
            }
            size = s.asInt();
        }
        ChannelSftp f = (ChannelSftp) conn.target().openChannel("sftp");
        try {
            f.connect();
            String realDir = resolvedDir(f, dir);
            return size == null ? pull(f, path, dir, realDir) : push(f, path, size, dir, realDir, content);
        } catch (Refused refused) {
            return new PcCallApi.Result(false, null, null, null, refused.getMessage());
        } finally {
            f.disconnect();
        }
    }

    // ---- the app's path rules (core/remoteTools.ts) ----

    /** An absolute directory or path, {@code ~}, or one under {@code ~/}; refused otherwise. */
    static String location(JsonNode raw, String what) throws Refused {
        String p = raw != null && raw.isTextual() ? raw.asText() : null;
        if (p == null || p.isBlank() || CONTROL.matcher(p).find()) {
            throw new Refused(Words.say("kept.badLocation", "what", what, "path", (p == null ? "undefined" : quoted(p))));
        }
        if (!(p.startsWith("/") || p.equals("~") || p.startsWith("~/"))) {
            throw new Refused(Words.say("kept.locationNotRooted", "what", what, "path", quoted(p)));
        }
        return p;
    }

    /** The shell word for {@code dir}, single-quoted, the home's tilde left unquoted so the remote shell expands it. */
    static String dirWord(String dir) {
        if (dir.equals("~") || dir.equals("~/")) {
            return "~";
        }
        if (dir.startsWith("~/")) {
            return "~/" + shellQuote(dir.substring(2));
        }
        return shellQuote(dir);
    }

    // Trap: the guard is `|| exit` on a line of its own, not `cd … && <command>` — `&&` binds only the first pipeline of a command.
    static String commandInDir(String dir, String command) {
        return "cd -- " + dirWord(dir) + " || exit\n" + command;
    }

    static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** A path as SFTP is asked for it: the home is SFTP's starting directory, so {@code ~} is {@code .} and {@code ~/rest} is {@code rest}. */
    static String sftpPath(String p) {
        if (p.equals("~") || p.equals("~/")) {
            return ".";
        }
        if (p.startsWith("~/")) {
            String rest = p.substring(2).replaceFirst("^/+", "");
            return rest.isEmpty() ? "." : rest;
        }
        return p;
    }

    /** Whether {@code path} is {@code dir} or inside it — both absolute, as the host resolved them. */
    static boolean isInside(String dir, String path) {
        if (!dir.startsWith("/") || !path.startsWith("/")) {
            return false;
        }
        String d = normalize(dir);
        String p = normalize(path);
        if (d.equals("/")) {
            return true;
        }
        return p.equals(d) || p.startsWith(d + "/");
    }

    static String fileNameOf(String path) throws Refused {
        String name = basename(path);
        if (name.isEmpty() || name.equals(".") || name.equals("..") || name.equals("~") || path.endsWith("/")) {
            throw new Refused(Words.say("remote.notAFile", "path", quoted(path)));
        }
        return name;
    }

    static String parentOf(String path) {
        if (path.startsWith("~/") && !path.substring(2).contains("/")) {
            return "~";
        }
        String trimmed = path.replaceFirst("/+$", "");
        int slash = trimmed.lastIndexOf('/');
        if (slash < 0) {
            return ".";
        }
        return slash == 0 ? "/" : trimmed.substring(0, slash);
    }

    // ---- SFTP ----

    private static String resolvedDir(ChannelSftp f, String dir) throws Refused, IOException {
        String real;
        try {
            real = realpath(f, dir);
        } catch (IOException e) {
            throw new Refused(Words.say("kept.noStartDir", "error", e.getMessage()));
        }
        if (!stat(f, real).isDir()) {
            throw new Refused(Words.say("kept.notADirectory", "dir", dir));
        }
        return real;
    }

    private static Refused outside(String path, String real, String dir, String realDir) {
        String via = real.equals(path) ? "" : " (" + real + ")";
        return new Refused(Words.say("kept.outside", "path", path, "via", via, "dir", dir, "real", (realDir.equals(dir) ? "" : " (" + realDir + ")")));
    }

    private static PcCallApi.Result pull(ChannelSftp f, String path, String dir, String realDir) throws Refused, IOException {
        String real;
        try {
            real = realpath(f, path);
        } catch (IOException e) {
            throw new Refused(Words.say("kept.noFile", "error", e.getMessage()));
        }
        if (!isInside(realDir, real)) {
            throw outside(path, real, dir, realDir);
        }
        SftpATTRS st = stat(f, real);
        if (!st.isReg()) {
            throw new Refused(Words.say("kept.pullNotRegular", "path", path));
        }
        if (st.getSize() > PcCalls.FILE_MAX_BYTES) {
            throw new Refused(Words.say("kept.pullTooBig", "path", path, "size", st.getSize(), "max", PcCalls.FILE_MAX_BYTES));
        }
        // Read up to the bound whatever the size said: the file may grow while it is read.
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (InputStream in = f.get(literal(real))) {
            byte[] buf = new byte[32 * 1024];
            for (int n; (n = in.read(buf)) >= 0; ) {
                if (data.size() + n > PcCalls.FILE_MAX_BYTES) {
                    throw new Refused(Words.say("kept.readTooBig", "max", PcCalls.FILE_MAX_BYTES));
                }
                data.write(buf, 0, n);
            }
        } catch (SftpException e) {
            throw new IOException(real + ": " + e.getMessage(), e);
        }
        return new PcCallApi.Result(true, null, null, null, null, null, null, Base64.getEncoder().encodeToString(data.toByteArray()));
    }

    private static PcCallApi.Result push(ChannelSftp f, String path, int size, String dir, String realDir, Content content)
            throws Refused, IOException {
        String name = fileNameOf(path);
        String parent = parentOf(path);
        String realParent;
        try {
            realParent = realpath(f, parent);
        } catch (IOException e) {
            throw new Refused(Words.say("kept.noTargetDir", "error", e.getMessage()));
        }
        if (!isInside(realDir, realParent)) {
            throw outside(parent, realParent, dir, realDir);
        }
        String target = normalize(realParent + "/" + name);
        // What is there now: a link is followed and must stay inside too; anything but a regular file is never replaced.
        SftpATTRS there = lstatOrNull(f, target);
        String dest = target;
        if (there != null && there.isLink()) {
            try {
                dest = realpath(f, target);
            } catch (IOException e) {
                throw new Refused(Words.say("kept.deadLink", "path", path));
            }
            if (!isInside(realDir, dest)) {
                throw outside(path, dest, dir, realDir);
            }
            if (!stat(f, dest).isReg()) {
                throw new Refused(Words.say("kept.pushNotRegular", "path", path));
            }
        } else if (there != null && !there.isReg()) {
            throw new Refused(Words.say("kept.pushNotRegular", "path", path));
        }
        byte[] bytes = content.read();
        if (bytes == null) {
            throw new Refused(Words.say("kept.contentGone"));
        }
        if (bytes.length != size) {
            throw new Refused(Words.say("kept.contentSize", "got", bytes.length, "size", size));
        }
        try {
            // _put takes the path as written: put would read a '*' or '?' in it as a pattern.
            f._put(new ByteArrayInputStream(bytes), dest, null, ChannelSftp.OVERWRITE);
        } catch (SftpException e) {
            throw new IOException(dest + ": " + e.getMessage(), e);
        }
        return new PcCallApi.Result(true, null, Words.say("kept.wrote", "path", dest, "size", bytes.length), null, null);
    }

    private static String realpath(ChannelSftp f, String p) throws IOException {
        try {
            return f.realpath(sftpPath(p));
        } catch (SftpException e) {
            throw new IOException(p + ": " + e.getMessage(), e);
        }
    }

    private static SftpATTRS stat(ChannelSftp f, String p) throws IOException {
        try {
            return f.stat(literal(p));
        } catch (SftpException e) {
            throw new IOException(p + ": " + e.getMessage(), e);
        }
    }

    private static SftpATTRS lstatOrNull(ChannelSftp f, String p) throws IOException {
        try {
            return f.lstat(literal(p));
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                return null;
            }
            throw new IOException(p + ": " + e.getMessage(), e);
        }
    }

    // JSch reads '*' and '?' in a path as a pattern for stat, lstat and get; escaped, the path is the one named.
    static String literal(String p) {
        return p.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?");
    }

    private static String basename(String path) {
        String trimmed = path.replaceFirst("/+$", "");
        int slash = trimmed.lastIndexOf('/');
        return slash < 0 ? trimmed : trimmed.substring(slash + 1);
    }

    // posix.normalize for an absolute path, its trailing slashes off.
    static String normalize(String p) {
        Deque<String> parts = new ArrayDeque<>();
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                parts.pollLast();
            } else {
                parts.addLast(seg);
            }
        }
        return "/" + String.join("/", parts);
    }

    // JSON.stringify of a string, as the app's words print it.
    private static String quoted(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
