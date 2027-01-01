package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.nativeapp.AppLink;
import com.daquv.quviagent.nativeapp.LinkWorkSpace;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.JSchException;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The work space on a {@code password} domain (RD-I35): each terminal the person opens in their app is one SSH session here with the
 * people's shared account, each files pane another ({@link KeptFiles}), on the session path an approved call takes
 * ({@link KeptSessions#connect}). The app shows and sends; it never sees the account.
 *
 * <p>Contract: a session belongs to the link that opened it — no other link can name it — and ends with it.
 */
@Slf4j
@Service
class KeptWorkSpace implements LinkWorkSpace {

    static final String LINK_CLOSED = "the app's link closed";
    private static final int SIDE_MAX = 1000;
    private static final long KEY_WEIGHT = 64;

    private final KeptSessions sessions;
    private final PersonLanguage languages;
    private final DomainSessionRecords records;
    private final long fileMaxBytes;
    private final AtomicInteger ids = new AtomicInteger();
    private final AtomicInteger threads = new AtomicInteger();
    private final Map<Integer, Shell> shells = new ConcurrentHashMap<>();
    private final Map<Integer, KeptFiles> files = new ConcurrentHashMap<>();
    private final ExecutorService runs = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "work-space-" + threads.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    KeptWorkSpace(KeptSessions sessions, DomainSessionRecords records, RemoteDirSettings settings, PersonLanguage languages) {
        this.languages = languages;
        this.sessions = sessions;
        this.records = records;
        this.fileMaxBytes = settings.filesMaxBytes();
    }

    @PreDestroy
    void stop() {
        shells.values().forEach(s -> s.end("the server is stopping or restarting"));
        files.values().forEach(f -> f.end("the server is stopping or restarting"));
        runs.shutdownNow();
    }

    @Override
    public boolean handle(AppLink link, JsonNode m) {
        try (Words.Scope spoken = languages.speakTo(link.userId())) {
            return handled(link, m);
        }
    }

    private boolean handled(AppLink link, JsonNode m) {
        switch (m.path("type").asText("")) {
            case "shell_open" -> runs.execute(Words.carry(() -> openShell(link, m)));
            case "sftp_open" -> runs.execute(Words.carry(() -> openFiles(link, m)));
            case "shell_input" -> {
                Shell s = shell(link, m);
                if (s != null) {
                    s.input(m.path("data").asText(""));
                }
            }
            case "shell_resize" -> {
                Shell s = shell(link, m);
                if (s != null) {
                    s.lane.run(KEY_WEIGHT, () -> s.channel.setPtySize(side(m, "cols", 80), side(m, "rows", 24), 0, 0));
                }
            }
            case "shell_close" -> {
                Shell s = shell(link, m);
                if (s != null) {
                    runs.execute(() -> s.end("the person closed it"));
                }
            }
            case "sftp_op" -> {
                KeptFiles f = files.get(m.path("sftp").asInt());
                if (f == null || f.link() != link) {
                    link.send(KeptFiles.refusal(m, Words.say("files.paneClosed")));
                } else {
                    f.op(m);
                }
            }
            case "sftp_close" -> {
                KeptFiles f = files.get(m.path("sftp").asInt());
                if (f != null && f.link() == link) {
                    runs.execute(() -> f.end("the person closed it"));
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private Shell shell(AppLink link, JsonNode m) {
        Shell s = shells.get(m.path("shell").asInt());
        return s != null && s.link == link ? s : null;
    }

    private static int side(JsonNode m, String field, int otherwise) {
        int n = m.path(field).asInt(otherwise);
        return n < 1 ? otherwise : Math.min(n, SIDE_MAX);
    }

    private void openFiles(AppLink link, JsonNode m) {
        try {
            KeptSessions.Opened opened = sessions.connect(link, m.path("domain").asText(""), KeptSessions.FILES, null, KeptAccounts.Kind.SHARED);
            int id = ids.incrementAndGet();
            KeptFiles f;
            try {
                f = KeptFiles.open(id, link, opened, records, runs, fileMaxBytes, () -> files.remove(id));
            } catch (IOException | JSchException | RuntimeException e) {
                opened.end(records, "sftp refused: " + e.getMessage());
                throw new IOException(Words.say("files.sftpFailed", "error", e.getMessage()), e);
            }
            files.put(id, f);
            ObjectNode answer = answer("sftp_opened", m).put("sftp", id).put("home", f.home());
            link.send(answer.toString());
            opened.conn().whenEnded(() -> runs.execute(() -> f.end(link.isOpen() ? "the connection ended" : LINK_CLOSED)));
        } catch (KeptSessions.SessionRefused | IOException | RuntimeException e) {
            failed(link, "sftp_failed", m, e);
        }
    }

    private void openShell(AppLink link, JsonNode m) {
        try {
            KeptSessions.Opened opened = sessions.connect(link, m.path("domain").asText(""), KeptSessions.SHELL, null, KeptAccounts.Kind.SHARED);
            Shell s;
            Reader out;
            try {
                ChannelShell channel = (ChannelShell) opened.conn().target().openChannel("shell");
                channel.setPtyType("xterm-256color", side(m, "cols", 80), side(m, "rows", 24), 0, 0);
                // On a terminal the remote merges its errors into the output; JSch fails on such a frame with nowhere to put it.
                channel.setExtOutputStream(OutputStream.nullOutputStream());
                out = new InputStreamReader(channel.getInputStream(), StandardCharsets.UTF_8);
                s = new Shell(ids.incrementAndGet(), link, opened, channel, channel.getOutputStream());
                channel.connect();
            } catch (IOException | JSchException | RuntimeException e) {
                opened.end(records, "shell refused: " + e.getMessage());
                throw new IOException(Words.say("files.terminalFailed", "error", e.getMessage()), e);
            }
            shells.put(s.id, s);
            link.send(answer("shell_opened", m).put("shell", s.id).toString());
            s.show(out);
        } catch (KeptSessions.SessionRefused | IOException | RuntimeException e) {
            failed(link, "shell_failed", m, e);
        }
    }

    private static ObjectNode answer(String type, JsonNode asked) {
        ObjectNode a = JsonMappers.DEFAULT.createObjectNode().put("type", type);
        if (asked.path("ref").isTextual()) {
            a.put("ref", asked.path("ref").asText());
        }
        return a;
    }

    private static void failed(AppLink link, String type, JsonNode asked, Exception e) {
        link.send(answer(type, asked).put("reason", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()).toString());
    }

    /** One terminal. */
    private final class Shell {
        private final int id;
        private final AppLink link;
        private final KeptSessions.Opened opened;
        private final ChannelShell channel;
        private final OutputStream in;
        private final ShellInputLines lines;
        private final Lane lane = new Lane(runs);
        private final AtomicBoolean ended = new AtomicBoolean();

        Shell(int id, AppLink link, KeptSessions.Opened opened, ChannelShell channel, OutputStream in) {
            this.id = id;
            this.link = link;
            this.opened = opened;
            this.channel = channel;
            this.in = in;
            this.lines = new ShellInputLines(line -> records.input(opened.session(), line));
        }

        void input(String data) {
            boolean taken = lane.run(data.length() + KEY_WEIGHT, () -> {
                lines.typed(data);
                try {
                    in.write(data.getBytes(StandardCharsets.UTF_8));
                    in.flush();
                } catch (IOException e) {
                    end("the terminal's input failed");
                }
            });
            if (!taken) {
                runs.execute(() -> end("the server does not take the input"));
            }
        }

        // The output until it ends. It is never recorded; it only tells which input the screen showed.
        void show(Reader out) {
            char[] buf = new char[16 * 1024];
            try {
                for (int n; (n = out.read(buf)) >= 0; ) {
                    String text = new String(buf, 0, n);
                    lines.shown(text);
                    if (!link.sendWhenDrained(JsonMappers.DEFAULT.createObjectNode().put("type", "shell_output").put("shell", id)
                            .put("data", text).toString())) {
                        break;
                    }
                }
            } catch (IOException e) {
                log.debug("[work-space] a terminal's output ended: {}", e.getMessage());
            }
            end(link.isOpen() ? "the remote shell ended" : LINK_CLOSED);
        }

        void end(String reason) {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            shells.remove(id);
            lines.close();
            channel.disconnect();
            opened.end(records, reason);
            link.send(JsonMappers.DEFAULT.createObjectNode().put("type", "shell_close").put("shell", id).toString());
        }
    }
}
