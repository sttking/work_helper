package com.daquv.quviagent.remotedir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.atrest.AgeIdentity;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Accounts, the secret of a client registered in advance for an MCP Server (PID-I36), or the value of one secret field of a setting,
 * that a command on an attached server printed encrypted to this quring (RD-I31): the sandbox, the model and the app see only the
 * ciphertext, and only quring opens it, for the person's card.
 *
 * <p>Contract: the text is taken from the recorded result of the person's own command in the same conversation, never from what the
 * agent passes — so the server and the command the card names are the ones it came from. The agent passes the {@link #idOf id} of the
 * text, which holds the card and the write to the same one.
 */
@Service
public class SealedAccounts {

    private static final String SECRET = "sealedAccounts";
    private static final Pattern SEALED = Pattern.compile(
            "-----BEGIN AGE ENCRYPTED FILE-----[A-Za-z0-9+/=\\s]+-----END AGE ENCRYPTED FILE-----");

    /** What one command's output held. {@code accounts} by customer domain. */
    public record Opened(String callId, String host, String command, Map<String, KeptAccounts.Input> accounts) {
        @Override
        public String toString() {
            return "Opened[" + callId + ", " + accounts.keySet() + "]";
        }
    }

    /** The client's secret, for the one MCP Server address and the one client the text itself names. */
    public record OpenedClient(String callId, String host, String command, String address, String clientId, String clientSecret) {
        @Override
        public String toString() {
            return "OpenedClient[" + callId + ", " + address + ", " + clientId + "]";
        }
    }

    /** The value of one secret field, for the area and the field the text itself names. */
    public record OpenedValue(String callId, String host, String command, String value) {
        @Override
        public String toString() {
            return "OpenedValue[" + callId + "]";
        }
    }

    private final DeploymentSecrets secrets;
    private final PcCalls calls;

    SealedAccounts(DeploymentSecrets secrets, PcCalls calls) {
        this.secrets = secrets;
        this.calls = calls;
    }

    /** The age recipient a server encrypts to — public. */
    public String recipient() {
        return identity().recipient();
    }

    /** @return empty when no command of this person's in this conversation printed that text lately, or it does not open here */
    public Optional<Opened> open(String sessionId, String person, String id) {
        return read(sessionId, person, id, (o, plain) -> accounts(plain)
                .map(a -> new Opened(o.callId(), o.host(), o.command(), a)));
    }

    /** @return empty as {@link #open} is, or when the text holds no client */
    public Optional<OpenedClient> openClient(String sessionId, String person, String id) {
        return read(sessionId, person, id, SealedAccounts::client);
    }

    /** @return empty as {@link #open} is, or when the first line of the text is not {@code <area>/<field>} */
    public Optional<OpenedValue> openValue(String sessionId, String person, String id, String area, String field) {
        return read(sessionId, person, id, (o, plain) -> value(plain, area + "/" + field)
                .map(v -> new OpenedValue(o.callId(), o.host(), o.command(), v)));
    }

    private <T> Optional<T> read(String sessionId, String person, String id, BiFunction<PcCalls.Output, byte[], Optional<T>> as) {
        if (sessionId == null || person == null || id == null) {
            return Optional.empty();
        }
        for (PcCalls.Output o : calls.recentOutputs(sessionId, person)) {
            Matcher m = SEALED.matcher(o.stdout());
            while (m.find()) {
                if (idOf(m.group()).equals(id)) {
                    return identity().openArmored(m.group()).flatMap(plain -> as.apply(o, plain));
                }
            }
        }
        return Optional.empty();
    }

    /** The first 20 hexadecimal digits of the SHA-256 of the armored text without its white space. */
    static String idOf(String armored) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(armored.replaceAll("\\s", "").getBytes(StandardCharsets.US_ASCII))).substring(0, 20);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private AgeIdentity identity() {
        return new AgeIdentity(secrets.get(SECRET));
    }

    // {"accounts": {"<domain>": {"username", "password" | "privateKey", "passphrase"?, "sudoPassword"?, "jump"?: {…}}}}
    private static Optional<Map<String, KeptAccounts.Input>> accounts(byte[] plain) {
        try {
            JsonNode all = JsonMappers.DEFAULT.readTree(plain).path("accounts");
            Map<String, KeptAccounts.Input> out = new LinkedHashMap<>();
            all.fields().forEachRemaining(e -> out.put(e.getKey(), new KeptAccounts.Input(leg(e.getValue()),
                    e.getValue().path("jump").isObject() ? leg(e.getValue().get("jump")) : null, text(e.getValue(), "sudoPassword"))));
            return out.isEmpty() ? Optional.empty() : Optional.of(out);
        } catch (IOException e) {
            return Optional.empty(); // the parser's words may quote the text
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    // {"mcpClient": {"address", "clientId", "clientSecret"}}
    private static Optional<OpenedClient> client(PcCalls.Output o, byte[] plain) {
        try {
            JsonNode n = JsonMappers.DEFAULT.readTree(plain).path("mcpClient");
            String address = text(n, "address");
            String clientId = text(n, "clientId");
            String clientSecret = text(n, "clientSecret");
            return address == null || clientId == null || clientSecret == null || clientSecret.isBlank() ? Optional.empty()
                    : Optional.of(new OpenedClient(o.callId(), o.host(), o.command(), address, clientId, clientSecret));
        } catch (IOException e) {
            return Optional.empty(); // the parser's words may quote the text
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    // The slot on the first line, the value after it: a shell writes this without quoting the value.
    private static Optional<String> value(byte[] plain, String slot) {
        try {
            String text = new String(plain, StandardCharsets.UTF_8);
            int end = text.indexOf('\n');
            if (end < 0 || !text.substring(0, end).strip().equals(slot)) {
                return Optional.empty();
            }
            String value = text.substring(end + 1);
            // A one-line value loses the line break its command ended with; a private key keeps its lines as they are.
            String line = value.replaceFirst("\\R\\z", "");
            return Optional.of(line.indexOf('\n') < 0 ? line : value);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private static KeptAccounts.Leg leg(JsonNode n) {
        return new KeptAccounts.Leg(text(n, "username"), text(n, "password"), text(n, "privateKey"), text(n, "passphrase"));
    }

    private static String text(JsonNode n, String field) {
        return n.path(field).isTextual() ? n.get(field).asText() : null;
    }
}
