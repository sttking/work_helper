package com.daquv.quviagent.remotedir;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * The host keys of {@code password} domains (RD-I31): verified by quring, which ends the session's encryption, pinned per domain and
 * role on the first connect after the connecting person confirmed the fingerprint in the app, and a changed key refused. Only a
 * domain manager forgetting the pins lets a new key be confirmed.
 */
@Slf4j
@Service
public class DomainHostKeys {

    /** The domain's own target, or its one customer-side jump host. */
    public enum Role {
        TARGET, JUMP;

        String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** {@code MATCH} the pinned key at the pinned address; {@code UNPINNED} nothing pinned yet; {@code CHANGED} another key, or the pin's other address. */
    enum Verdict {
        MATCH, UNPINNED, CHANGED
    }

    private final QuringDomainHostKeyRepository keys;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    DomainHostKeys(QuringDomainHostKeyRepository keys, PlatformTransactionManager transactions) {
        this(keys, new TransactionTemplate(transactions), Clock.systemUTC());
    }

    DomainHostKeys(QuringDomainHostKeyRepository keys, TransactionTemplate tx, Clock clock) {
        this.keys = keys;
        this.tx = tx;
        this.clock = clock;
    }

    /** The OpenSSH form of a raw host key's fingerprint: {@code SHA256:<base64 without padding>}. */
    static String fingerprint(byte[] key) {
        try {
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    Verdict verdict(String domain, Role role, String host, int port, String fingerprint) {
        Optional<QuringDomainHostKey> pin = keys.findById(new QuringDomainHostKey.Key(domain, role.wire()));
        if (pin.isEmpty()) {
            return Verdict.UNPINNED;
        }
        QuringDomainHostKey p = pin.get();
        boolean same = p.getHostName().equalsIgnoreCase(host) && p.getPortNo() == port && p.getFingerprint().equals(fingerprint);
        return same ? Verdict.MATCH : Verdict.CHANGED;
    }

    /**
     * Pins the key a person confirmed — {@code MATCH} when it is pinned now (by this call, or by someone who confirmed the same key at
     * the same moment), {@code CHANGED} when another key was pinned in between.
     */
    Verdict pin(String domain, Role role, String host, int port, String fingerprint, String by) {
        QuringDomainHostKey row = new QuringDomainHostKey(domain, role.wire(), host, port, fingerprint, by,
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        try {
            tx.executeWithoutResult(status -> keys.saveAndFlush(row));
        } catch (DataIntegrityViolationException lost) {
            return verdict(domain, role, host, port, fingerprint);
        }
        log.info("[domain-host-key] pinned domain={} role={} {}:{} {} by={}", domain, role.wire(), host, port, fingerprint, by);
        return Verdict.MATCH;
    }

    public boolean pinned(String domain) {
        return !keys.findByDomainName(domain).isEmpty();
    }

    /** A domain manager's word that the domain's keys may be confirmed again. */
    public boolean forget(String domain, String by) {
        Integer n = tx.execute(status -> keys.forget(domain));
        if (n != null && n > 0) {
            log.info("[domain-host-key] forgotten domain={} by={}", domain, by);
            return true;
        }
        return false;
    }
}
