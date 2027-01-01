package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.daquv.quviagent.nativeapp.AppLink;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

/**
 * One files pane of the work space on a {@code password} domain (RD-I35): the app's {@code sftp_op} messages on one SSH session, a
 * file moved in pieces of at most {@link #CHUNK} bytes. Each operation is recorded as a command before it is done — never a piece of a
 * file, a listing or an answer.
 *
 * <p>Contract: a resumed upload leaves neither a hole nor a tail — it goes on in a file that holds at least {@code offset} bytes and
 * at most the stated size — and no upload writes past the size it stated.
 *
 * <p>Trap: a {@link ChannelSftp} does one thing at a time and an open transfer's writes are confirmed later than they are sent, so
 * every transfer has a channel of its own. A channel is used again only after its transfer ended whole.
 */
final class KeptFiles {

    /** The app's own piece size ({@code SFTP_CHUNK}). */
    static final int CHUNK = 256 * 1024;
    /** The largest answer a frame of the link carries (1 MiB on the way to the app), with room for its envelope. */
    static final int ANSWER_MAX_BYTES = 1000 * 1024;
    private static final long OP_WEIGHT = 1024;

    /** Why an operation was not done, in the person's words. */
    private static final class Refused extends IOException {
        Refused(String message) {
            super(message);
        }
    }

    private static final class Transfer {
        private final ChannelSftp channel;
        private final String path;
        private final long size;
        private final OutputStream up;
        private final InputStream down;
        private final Lane lane;
        private long at;

        Transfer(ChannelSftp channel, String path, long at, long size, OutputStream up, InputStream down, Lane lane) {
            this.channel = channel;
            this.path = path;
            this.at = at;
            this.size = size;
            this.up = up;
            this.down = down;
            this.lane = lane;
        }
    }

    private final int id;
    private final AppLink link;
    private final KeptSessions.Opened opened;
    private final DomainSessionRecords records;
    private final Executor threads;
    private final long maxBytes;
    private final Runnable gone;
    private final ChannelSftp main;
    private final String home;
    private final Lane lane;
    private final Map<Integer, Transfer> transfers = new ConcurrentHashMap<>();
    private final Deque<ChannelSftp> idle = new ConcurrentLinkedDeque<>();
    private final AtomicInteger handles = new AtomicInteger();
    private final AtomicBoolean ended = new AtomicBoolean();

    private KeptFiles(int id, AppLink link, KeptSessions.Opened opened, DomainSessionRecords records, Executor threads, long maxBytes,
                      Runnable gone, ChannelSftp main, String home) {
        this.id = id;
        this.link = link;
        this.opened = opened;
        this.records = records;
        this.threads = threads;
        this.maxBytes = maxBytes;
        this.gone = gone;
        this.main = main;
        this.home = home;
        this.lane = new Lane(threads);
    }

    /** @param maxBytes the largest file moved, 0 for any @param gone run once when the pane ended */
    static KeptFiles open(int id, AppLink link, KeptSessions.Opened opened, DomainSessionRecords records, Executor threads, long maxBytes,
                          Runnable gone) throws JSchException, IOException {
        ChannelSftp main = channel(opened);
        String home;
        try {
            home = main.realpath(KeptRemoteRun.sftpPath(opened.dir()));
        } catch (SftpException absent) {
            try {
                home = main.realpath(".");
            } catch (SftpException e) {
                throw new IOException(e.getMessage(), e);
            }
        }
        return new KeptFiles(id, link, opened, records, threads, maxBytes, gone, main, KeptRemoteRun.normalize(home));
    }

    private static ChannelSftp channel(KeptSessions.Opened opened) throws JSchException {
        ChannelSftp c = (ChannelSftp) opened.conn().target().openChannel("sftp");
        c.connect();
        return c;
    }

    AppLink link() {
        return link;
    }

    /** Where the pane starts: the domain's directory as the host resolves it, or the login's home when it is not there. */
    String home() {
        return home;
    }

    static String refusal(JsonNode asked, String error) {
        return result(asked).put("ok", false).put("error", error).toString();
    }

    private static ObjectNode result(JsonNode asked) {
        return JsonMappers.DEFAULT.createObjectNode().put("type", "sftp_result").put("sftp", asked.path("sftp").asInt())
                .put("ref", asked.path("ref").asText(""));
    }

    /** One operation, answered with its {@code ref} — a transfer's pieces in their order, apart from everything else. */
    void op(JsonNode m) {
        JsonNode req = m.path("req");
        Transfer t = transfers.get(req.path("handle").asInt());
        boolean taken = (t == null ? lane : t.lane).run(OP_WEIGHT + req.path("data").asText("").length(), () -> {
            String said;
            try {
                ObjectNode done = result(m).put("ok", true);
                run(req, done);
                said = done.toString();
            } catch (SftpException | JSchException | IOException | RuntimeException e) {
                said = refusal(m, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            link.sendWhenDrained(said);
        });
        if (!taken) {
            link.send(refusal(m, Words.say("files.busy")));
        }
    }

    void end(String reason) {
        if (!ended.compareAndSet(false, true)) {
            return;
        }
        gone.run();
        opened.end(records, reason);
        link.send(JsonMappers.DEFAULT.createObjectNode().put("type", "sftp_close").put("sftp", id).toString());
    }

    private void run(JsonNode req, ObjectNode answer) throws SftpException, JSchException, IOException {
        switch (req.path("op").asText("")) {
            case "list" -> list(path(req, "path"), answer);
            case "stat" -> {
                String p = path(req, "path");
                record("stat", p);
                // The link's target: what an upload or a download at this path would touch.
                SftpATTRS a = statOrNull(main, p);
                if (a == null) {
                    answer.put("missing", true);
                } else {
                    String name = p.substring(p.lastIndexOf('/') + 1);
                    entry(answer.putObject("entry"), name.isEmpty() ? "/" : name, a);
                }
            }
            case "mkdir" -> {
                String p = path(req, "path");
                record("mkdir", p);
                // Trap: JSch reads no pattern in mkdir's path, so it takes the name as it is.
                at(p, () -> main.mkdir(p));
            }
            case "rename" -> {
                String from = path(req, "from");
                String to = path(req, "to");
                record(line("rename").put("from", from).put("to", to));
                // Trap: JSch renames with posix-rename where the server has it, which replaces what already has the name.
                if (isThere(to)) {
                    throw new Refused(Words.say("files.alreadyThere", "path", to));
                }
                at(from, () -> main.rename(literal(from), literal(to)));
            }
            case "remove" -> {
                String p = path(req, "path");
                boolean dir = req.path("dir").asBoolean();
                record(line("remove").put("path", p).put("dir", dir));
                if (dir) {
                    at(p, () -> main.rmdir(literal(p)));
                } else {
                    at(p, () -> main.rm(literal(p)));
                }
            }
            case "chmod" -> {
                String p = path(req, "path");
                int mode = req.path("mode").isInt() ? req.path("mode").asInt() : -1;
                if (mode < 0 || mode > 07777) {
                    throw new Refused(Words.say("files.badMode"));
                }
                record(line("chmod").put("path", p).put("mode", String.format("%04o", mode)));
                at(p, () -> main.chmod(mode, literal(p)));
            }
            case "upload_begin" -> answer.put("handle", upload(req));
            case "upload_chunk" -> {
                Transfer t = transfer(req, true);
                byte[] data = Base64.getDecoder().decode(req.path("data").asText(""));
                if (data.length > CHUNK) {
                    throw new Refused(Words.say("files.pieceTooBig"));
                }
                if (t.at + data.length > t.size) {
                    throw new Refused(Words.say("files.moreThanSaid"));
                }
                t.up.write(data);
                t.at += data.length;
            }
            case "upload_end" -> {
                Transfer t = transfer(req, true);
                transfers.remove(req.path("handle").asInt());
                finish(t);
                record(line("upload_end").put("path", t.path).put("size", t.at));
                if (t.at != t.size) {
                    throw new Refused(Words.say("files.sizeDiffers", "sent", t.at, "size", t.size));
                }
            }
            case "download_begin" -> download(req, answer);
            case "download_chunk" -> {
                Transfer t = transfer(req, false);
                byte[] data = t.down.readNBytes(CHUNK);
                t.at += data.length;
                if (data.length == 0) {
                    transfers.remove(req.path("handle").asInt());
                    finish(t);
                }
                answer.put("data", Base64.getEncoder().encodeToString(data)).put("eof", data.length == 0);
            }
            case "transfer_abort" -> {
                Transfer t = transfers.remove(req.path("handle").asInt());
                if (t != null) {
                    record(line("abort").put("path", t.path).put("at", t.at));
                    try {
                        finish(t);
                    } catch (IOException e) {
                        // It is over either way; its channel went with it.
                    }
                }
            }
            default -> throw new Refused(Words.say("files.unknownWork"));
        }
    }

    private void list(String p, ObjectNode answer) throws IOException {
        record("list", p);
        List<ChannelSftp.LsEntry> found = new ArrayList<>();
        at(p, () -> {
            if (!main.stat(literal(p)).isDir()) {
                throw new SftpException(ChannelSftp.SSH_FX_FAILURE, Words.say("files.notAFolder"));
            }
            main.ls(literal(p), e -> {
                if (!e.getFilename().equals(".") && !e.getFilename().equals("..")) {
                    found.add(e);
                }
                return ChannelSftp.LsEntrySelector.CONTINUE;
            });
        });
        found.sort(Comparator.comparing((ChannelSftp.LsEntry e) -> !e.getAttrs().isDir()).thenComparing(ChannelSftp.LsEntry::getFilename));
        ArrayNode entries = answer.putArray("entries");
        found.forEach(e -> entry(entries.addObject(), e.getFilename(), e.getAttrs()));
        // A frame past the bound would end the whole link, every other session of the person with it.
        if (JsonMappers.DEFAULT.writeValueAsBytes(entries).length > ANSWER_MAX_BYTES) {
            throw new Refused(Words.say("files.tooMany", "path", p, "count", found.size()));
        }
    }

    private int upload(JsonNode req) throws JSchException, IOException {
        String p = path(req, "path");
        long size = count(req, "size");
        boolean resumed = req.path("offset").isNumber();
        long offset = resumed ? count(req, "offset") : 0;
        ObjectNode line = line("upload").put("path", p).put("size", size);
        record(resumed ? line.put("offset", offset) : line);
        bounded(size);
        if (offset > size) {
            throw new Refused(Words.say("files.resumePastSize", "offset", offset, "size", size));
        }
        return begin(p, c -> {
            if (!resumed) {
                return new Transfer(c, p, 0, size, c.put(literal(p), null, ChannelSftp.OVERWRITE, 0), null, new Lane(threads));
            }
            SftpATTRS there = statOrNull(c, p);
            if (there == null && offset > 0) {
                throw new Refused(Words.say("files.nothingToResume", "path", p));
            }
            long have = there == null ? 0 : there.getSize();
            if (offset > have) {
                throw new Refused(Words.say("files.resumePastThere", "offset", offset, "have", have));
            }
            if (have > size) {
                throw new Refused(Words.say("files.thereIsLarger", "have", have, "size", size));
            }
            // RESUME keeps the file and writes from its end plus what is given here.
            return new Transfer(c, p, offset, size, c.put(literal(p), null, ChannelSftp.RESUME, offset - have), null, new Lane(threads));
        });
    }

    private void download(JsonNode req, ObjectNode answer) throws JSchException, IOException {
        String p = path(req, "path");
        boolean resumed = req.path("offset").isNumber();
        long offset = resumed ? count(req, "offset") : 0;
        ObjectNode line = line("download").put("path", p);
        record(resumed ? line.put("offset", offset) : line);
        long[] size = new long[1];
        int handle = begin(p, c -> {
            SftpATTRS there = c.stat(literal(p));
            size[0] = there.getSize();
            if (there.isDir()) {
                throw new Refused(Words.say("files.isAFolder", "path", p));
            }
            bounded(size[0]);
            if (offset > size[0]) {
                throw new Refused(Words.say("files.downloadPastSize", "offset", offset, "size", size[0]));
            }
            return new Transfer(c, p, offset, size[0], null, c.get(literal(p), null, offset), new Lane(threads));
        });
        answer.put("handle", handle).put("size", size[0]);
    }

    private interface Begin {
        Transfer on(ChannelSftp c) throws SftpException, IOException;
    }

    private int begin(String p, Begin how) throws JSchException, IOException {
        ChannelSftp c = idle.pollFirst();
        if (c == null || !c.isConnected()) {
            c = channel(opened);
        }
        try {
            int handle = handles.incrementAndGet();
            transfers.put(handle, how.on(c));
            return handle;
        } catch (SftpException e) {
            c.disconnect();
            throw named(p, e);
        } catch (IOException | RuntimeException e) {
            c.disconnect();
            throw e;
        }
    }

    // Every write confirmed, or the read put away — and the channel free for the next one.
    private void finish(Transfer t) throws IOException {
        try {
            if (t.up != null) {
                t.up.close();
            } else {
                t.down.close();
            }
            idle.addFirst(t.channel);
        } catch (IOException | RuntimeException e) {
            t.channel.disconnect();
            throw new IOException(t.path + ": " + e.getMessage(), e);
        }
    }

    private Transfer transfer(JsonNode req, boolean up) throws Refused {
        Transfer t = transfers.get(req.path("handle").asInt());
        if (t == null || (t.up != null) != up) {
            throw new Refused(Words.say("files.notOpen"));
        }
        return t;
    }

    private void bounded(long size) throws Refused {
        if (maxBytes > 0 && size > maxBytes) {
            throw new Refused(Words.say("files.tooBig", "size", size, "max", maxBytes));
        }
    }

    private static long count(JsonNode req, String field) throws Refused {
        JsonNode n = req.path(field);
        if (!n.isIntegralNumber() || !n.canConvertToLong() || n.asLong() < 0) {
            throw new Refused(Words.say("files.badSize"));
        }
        return n.asLong();
    }

    private String path(JsonNode req, String field) throws Refused {
        String p = req.path(field).asText("");
        if (p.isBlank() || KeptRemoteRun.CONTROL.matcher(p).find()) {
            throw new Refused(Words.say("files.badPath"));
        }
        return KeptRemoteRun.normalize(p.startsWith("/") ? p : home + "/" + p);
    }

    private static ObjectNode line(String op) {
        return JsonMappers.DEFAULT.createObjectNode().put("tool", "sftp").put("op", op);
    }

    private void record(String op, String path) {
        record(line(op).put("path", path));
    }

    private void record(ObjectNode line) {
        records.input(opened.session(), line.toString());
    }

    private interface Act {
        void run() throws SftpException;
    }

    private static void at(String p, Act act) throws IOException {
        try {
            act.run();
        } catch (SftpException e) {
            throw named(p, e);
        }
    }

    private static IOException named(String p, SftpException e) {
        return new IOException(p + ": " + e.getMessage(), e);
    }

    private static SftpATTRS statOrNull(ChannelSftp c, String p) throws IOException {
        try {
            return c.stat(literal(p));
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                return null;
            }
            throw named(p, e);
        }
    }

    // The name itself, not a link's target: a link that leads nowhere has its name too.
    private boolean isThere(String p) throws IOException {
        try {
            main.lstat(literal(p));
            return true;
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) {
                return false;
            }
            throw named(p, e);
        }
    }

    // JSch reads '*' and '?' in a path as a pattern; escaped, the path is the one named.
    private static String literal(String p) {
        return KeptRemoteRun.literal(p);
    }

    private static void entry(ObjectNode into, String name, SftpATTRS a) {
        into.put("name", name).put("kind", a.isDir() ? "dir" : a.isReg() ? "file" : a.isLink() ? "link" : "other")
                .put("size", Math.max(0, a.getSize())).put("mtime", Integer.toUnsignedLong(a.getMTime()));
        if ((a.getFlags() & SftpATTRS.SSH_FILEXFER_ATTR_PERMISSIONS) != 0) {
            into.put("mode", a.getPermissions() & 07777);
        }
    }
}
