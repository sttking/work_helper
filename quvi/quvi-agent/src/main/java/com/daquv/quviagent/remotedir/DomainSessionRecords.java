package com.daquv.quviagent.remotedir;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.store.LongTexts;

import lombok.extern.slf4j.Slf4j;

/**
 * The record of the SSH sessions quring runs with a kept account (RD-I31): each opening and closing, and what was sent in it — a
 * call's exact command, a file operation as a command — never the output. Kept 90 days; there is no screen for it.
 *
 * <p>Contract: a session that cannot be opened in the record is not started ({@link #open} throws); a failure to write its input or
 * its close is logged and does not stop it — the record is evidence, not a gate.
 */
@Slf4j
@Service
public class DomainSessionRecords {

    static final String TEXT = "domain_session";
    static final String INPUT = "input";
    static final Duration KEEP = Duration.ofDays(90);
    private static final int REASON_MAX = 256;

    // A person's terminal may stand for days and a files pane move thousands of files: a line rewrites at most this much text.
    private static final int PAGE_CHARS = 8 * 1024;

    /** One open session's record. */
    static final class Opened {
        private final String id;
        private final StringBuilder page = new StringBuilder();
        private int pages;

        private Opened(String id) {
            this.id = id;
        }

        String id() {
            return id;
        }
    }

    private final QuringDomainSessionRepository sessions;
    private final LongTexts texts;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    DomainSessionRecords(QuringDomainSessionRepository sessions, LongTexts texts, PlatformTransactionManager transactions) {
        this(sessions, texts, new TransactionTemplate(transactions), Clock.systemUTC());
    }

    DomainSessionRecords(QuringDomainSessionRepository sessions, LongTexts texts, TransactionTemplate tx, Clock clock) {
        this.sessions = sessions;
        this.texts = texts;
        this.tx = tx;
        this.clock = clock;
    }

    Opened open(String domain, String userId, String device, String kind, String callId) {
        String id = UUID.randomUUID().toString().replace("-", "");
        String dev = device.length() > 128 ? device.substring(0, 128) : device;
        tx.executeWithoutResult(status -> sessions.saveAndFlush(new QuringDomainSession(id, domain, userId, dev, kind, callId, now())));
        log.info("[domain-session] open session={} kind={} domain={} user={} device={}", id, kind, domain, userId, dev);
        return new Opened(id);
    }

    /** What was sent in the session — one line, written as it is; in order, over as many texts as it takes. */
    void input(Opened s, String line) {
        if (line == null || line.isEmpty()) {
            return;
        }
        try {
            // One at a time: a files pane's transfers record beside each other.
            synchronized (s) {
                if (s.page.length() > PAGE_CHARS) {
                    s.page.setLength(0);
                    s.pages++;
                }
                // A NUL is a key a person can type and a text column cannot hold.
                s.page.append(s.page.isEmpty() ? "" : "\n").append(line.replace("\0", "^@"));
                String field = s.pages == 0 ? INPUT : String.format("%s.%06d", INPUT, s.pages);
                tx.executeWithoutResult(status -> texts.write(TEXT, s.id(), field, s.page.toString()));
            }
        } catch (RuntimeException e) {
            log.warn("[domain-session] input not recorded session={}: {}", s.id(), e.getClass().getSimpleName());
        }
    }

    void close(Opened s, String reason) {
        String why = reason == null ? null : reason.length() > REASON_MAX ? reason.substring(0, REASON_MAX) : reason;
        try {
            tx.executeWithoutResult(status -> sessions.findById(s.id()).ifPresent(r -> {
                r.end(now(), why);
                sessions.save(r);
            }));
            log.info("[domain-session] close session={} reason={}", s.id(), why);
        } catch (RuntimeException e) {
            log.warn("[domain-session] close not recorded session={}: {}", s.id(), e.getClass().getSimpleName());
        }
    }

    /** Deletes the sessions made more than {@link #KEEP} ago and what was sent in them. @return how many */
    @Scheduled(initialDelayString = "${quvi.agent.domain-session.sweep-ms:3600000}",
            fixedDelayString = "${quvi.agent.domain-session.sweep-ms:3600000}")
    public int sweep() {
        Integer n = tx.execute(status -> {
            int gone = 0;
            for (String id : sessions.startedBefore(now().minus(KEEP))) {
                texts.delete(TEXT, id);
                sessions.deleteById(id);
                gone++;
            }
            return gone;
        });
        if (n != null && n > 0) {
            log.info("[domain-session] {} session record(s) past {} days deleted", n, KEEP.toDays());
        }
        return n == null ? 0 : n;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
