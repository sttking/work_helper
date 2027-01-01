package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.KeyPair;

import lombok.extern.slf4j.Slf4j;

/**
 * The accounts quring keeps for {@code password} customer domains (RD-I31): per domain the people's shared account and, beside it,
 * the agent account a conversation's remote server logs in with where one is kept (RD-I8a).
 *
 * <p>Write-only: {@link #set} seals the secrets with quring's at-rest key; {@link #summary} answers the user names and which kind of
 * secret is kept, never a secret; {@link #open} is for the SSH session alone. No answer, log line or error carries a secret.
 */
@Slf4j
@Service
public class KeptAccounts {

    /** Which of a domain's kept accounts. */
    public enum Kind {
        SHARED, AGENT;

        String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why an account was not stored — the screen words each one. */
    public enum Refusal {
        NOT_FOUND, BAD_USERNAME, ONE_SECRET, BAD_KEY, TOO_LONG, JUMP_REQUIRED, JUMP_UNEXPECTED
    }

    public static final class Refused extends RuntimeException {
        private final Refusal reason;

        Refused(Refusal reason) {
            super("account refused: " + reason.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            this.reason = reason;
        }

        public Refusal reason() {
            return reason;
        }
    }

    /** One leg as a manager types it: a user name and exactly one of a password or a private key (with its passphrase, if any). */
    public record Leg(String username, String password, String privateKey, String passphrase) {
        @Override
        public String toString() {
            return "Leg[" + username + "]";
        }
    }

    /** {@code jump}: the customer-side jump host's account, exactly when the domain names one. {@code sudoPassword}: null or empty — none. */
    public record Input(Leg target, Leg jump, String sudoPassword) {
        @Override
        public String toString() {
            return "Input[" + target + ", jump=" + jump + "]";
        }
    }

    /** What a manager is shown. {@code auth} and {@code jumpAuth} are {@code password} or {@code key}. */
    public record Summary(String username, String auth, String jumpUsername, String jumpAuth, boolean sudo, String updatedBy,
                          LocalDateTime updatedAt) {
    }

    /** One leg's secret as opened for a session — never leaves the session. */
    record Secret(String username, String password, String privateKey, String passphrase) {
        @Override
        public String toString() {
            return "Secret[" + username + "]";
        }
    }

    /** {@code jump} null when the domain has none; {@code sudo} null when sudo is not answered. */
    record Opened(Secret target, Secret jump, String sudo) {
        @Override
        public String toString() {
            return "Opened[" + target + ", jump=" + jump + "]";
        }
    }

    static final String TEXT = "domain_account";
    static final String TARGET = "target";
    static final String JUMP = "jump";
    static final String SUDO = "sudo";
    static final String PASSWORD = "password";
    static final String KEY = "key";

    // Input bounds, not policy: a user name as POSIX allows it, a password a person can type, an OpenSSH private key file.
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._][A-Za-z0-9._-]{0,127}");
    private static final int PASSWORD_MAX = 1024;
    private static final int KEY_MAX = 16 * 1024;
    private static final int DOMAIN_MAX = 100;

    private final QuringDomainAccountRepository rows;
    private final LongTexts texts;
    private final AtRestCipher cipher;
    private final CustomerDomainStore domains;
    private final Clock clock;

    @Autowired
    KeptAccounts(QuringDomainAccountRepository rows, LongTexts texts, AtRestCipher cipher, CustomerDomainStore domains) {
        this(rows, texts, cipher, domains, Clock.systemUTC());
    }

    KeptAccounts(QuringDomainAccountRepository rows, LongTexts texts, AtRestCipher cipher, CustomerDomainStore domains, Clock clock) {
        this.rows = rows;
        this.texts = texts;
        this.cipher = cipher;
        this.domains = domains;
        this.clock = clock;
    }

    /** Stores or replaces the domain's account of {@code kind}. @throws Refused in words a screen can say */
    @Transactional
    public void set(String domain, Input input, String by, Kind kind) {
        Optional<CustomerDomainStore.CustomerDomain> d = domain == null || domain.length() > DOMAIN_MAX ? Optional.empty() : domains.find(domain);
        if (d.isEmpty()) {
            throw new Refused(Refusal.NOT_FOUND);
        }
        Checked target = leg(input.target());
        boolean hasJump = d.get().jump() != null;
        if (hasJump && input.jump() == null) {
            throw new Refused(Refusal.JUMP_REQUIRED);
        }
        if (!hasJump && input.jump() != null) {
            throw new Refused(Refusal.JUMP_UNEXPECTED);
        }
        Checked jump = input.jump() == null ? null : leg(input.jump());
        String sudo = input.sudoPassword() == null || input.sudoPassword().isEmpty() ? null : input.sudoPassword();
        if (sudo != null && sudo.length() > PASSWORD_MAX) {
            throw new Refused(Refusal.TOO_LONG);
        }
        QuringDomainAccount row = rows.findById(new QuringDomainAccount.Key(domain, kind.wire()))
                .orElseGet(() -> new QuringDomainAccount(domain, kind.wire()));
        row.replace(target.username(), target.auth(), jump == null ? null : jump.username(), jump == null ? null : jump.auth(), by,
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        rows.save(row);
        String id = textId(domain, kind);
        texts.delete(TEXT, id);
        texts.write(TEXT, id, TARGET, cipher.seal(target.secret().toString()));
        if (jump != null) {
            texts.write(TEXT, id, JUMP, cipher.seal(jump.secret().toString()));
        }
        if (sudo != null) {
            texts.write(TEXT, id, SUDO, cipher.seal(JsonMappers.DEFAULT.createObjectNode().put(PASSWORD, sudo).toString()));
        }
        log.info("[kept-account] set domain={} kind={} auth={} jump={} sudo={} by={}", domain, kind.wire(), target.auth(),
                jump == null ? "none" : jump.auth(), sudo != null, by);
    }

    @Transactional
    public boolean remove(String domain, String by, Kind kind) {
        QuringDomainAccount.Key key = new QuringDomainAccount.Key(domain, kind.wire());
        if (!rows.existsById(key)) {
            return false;
        }
        rows.deleteById(key);
        texts.delete(TEXT, textId(domain, kind));
        log.info("[kept-account] removed domain={} kind={} by={}", domain, kind.wire(), by);
        return true;
    }

    @Transactional(readOnly = true)
    public boolean has(String domain, Kind kind) {
        return rows.existsById(new QuringDomainAccount.Key(domain, kind.wire()));
    }

    @Transactional(readOnly = true)
    public Optional<Summary> summary(String domain, Kind kind) {
        return rows.findById(new QuringDomainAccount.Key(domain, kind.wire())).map(r -> new Summary(r.getUserName(), r.getAuthKind(),
                r.getJumpUserName(), r.getJumpAuthKind(), texts.read(TEXT, textId(domain, kind), SUDO) != null, r.getUpdatedBy(),
                r.getUpdatedAt()));
    }

    /** The account opened for one session — empty when none is kept or the key cannot open it (a key changed under the row). */
    @Transactional(readOnly = true)
    Optional<Opened> open(String domain, Kind kind) {
        Optional<QuringDomainAccount> row = rows.findById(new QuringDomainAccount.Key(domain, kind.wire()));
        if (row.isEmpty()) {
            return Optional.empty();
        }
        String id = textId(domain, kind);
        try {
            Secret target = secret(row.get().getUserName(), texts.read(TEXT, id, TARGET));
            String sealedJump = texts.read(TEXT, id, JUMP);
            Secret jump = row.get().getJumpUserName() == null || sealedJump == null ? null : secret(row.get().getJumpUserName(), sealedJump);
            String sealedSudo = texts.read(TEXT, id, SUDO);
            String sudo = sealedSudo == null ? null : JsonMappers.DEFAULT.readTree(cipher.open(sealedSudo)).path(PASSWORD).asText(null);
            return Optional.of(new Opened(target, jump, sudo));
        } catch (IOException | RuntimeException e) {
            log.warn("[kept-account] the {} account of domain={} could not be opened ({})", kind.wire(), domain, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Moves every secret sealed with a previous at-rest key to the current one. @return how many moved */
    @Transactional
    public int resealAll() {
        int moved = 0;
        List<String> ids = rows.findAll().stream().map(r -> r.getDomainName() + ":" + r.getAccountKind()).toList();
        for (String field : List.of(TARGET, JUMP, SUDO)) {
            for (Map.Entry<String, String> e : texts.readMany(TEXT, ids, field).entrySet()) {
                if (!cipher.isCurrent(e.getValue())) {
                    texts.write(TEXT, e.getKey(), field, cipher.reseal(e.getValue()));
                    moved++;
                }
            }
        }
        return moved;
    }

    static String textId(String domain, Kind kind) {
        return domain + ":" + kind.wire();
    }

    private Secret secret(String username, String sealed) throws IOException {
        if (sealed == null) {
            throw new IOException("no sealed secret");
        }
        JsonNode s = JsonMappers.DEFAULT.readTree(cipher.open(sealed));
        return new Secret(username, s.path(PASSWORD).asText(null), s.path("privateKey").asText(null), s.path("passphrase").asText(null));
    }

    private record Checked(String username, String auth, ObjectNode secret) {
    }

    // A user name, and exactly one of a password or a private key that opens (with its passphrase).
    private static Checked leg(Leg l) {
        String username = l == null || l.username() == null ? "" : l.username().strip();
        if (!USERNAME.matcher(username).matches()) {
            throw new Refused(Refusal.BAD_USERNAME);
        }
        String password = l.password() == null || l.password().isEmpty() ? null : l.password();
        String key = l.privateKey() == null || l.privateKey().isBlank() ? null : l.privateKey().strip() + "\n";
        String passphrase = l.passphrase() == null || l.passphrase().isEmpty() ? null : l.passphrase();
        if ((password == null) == (key == null)) {
            throw new Refused(Refusal.ONE_SECRET);
        }
        ObjectNode secret = JsonMappers.DEFAULT.createObjectNode();
        if (password != null) {
            if (password.length() > PASSWORD_MAX) {
                throw new Refused(Refusal.TOO_LONG);
            }
            secret.put(PASSWORD, password);
            return new Checked(username, PASSWORD, secret);
        }
        if (key.length() > KEY_MAX || (passphrase != null && passphrase.length() > PASSWORD_MAX)) {
            throw new Refused(Refusal.TOO_LONG);
        }
        if (!opens(key, passphrase)) {
            throw new Refused(Refusal.BAD_KEY);
        }
        secret.put("privateKey", key);
        if (passphrase != null) {
            secret.put("passphrase", passphrase);
        }
        return new Checked(username, KEY, secret);
    }

    // A private key this client can log in with — read, and opened by its passphrase when it is encrypted.
    static boolean opens(String key, String passphrase) {
        try {
            KeyPair pair = KeyPair.load(new JSch(), key.getBytes(StandardCharsets.UTF_8), null);
            try {
                return !pair.isEncrypted() || (passphrase != null && pair.decrypt(passphrase.getBytes(StandardCharsets.UTF_8)));
            } finally {
                pair.dispose();
            }
        } catch (JSchException | RuntimeException | OutOfMemoryError e) {
            // Trap: a wrong passphrase decrypts to noise, and JSch allocates whatever length it reads there — one array too big to
            // have, not a heap that is full. Nothing but JSch reading this key belongs in this try.
            return false;
        }
    }
}
