package com.daquv.quviweb.agent;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import com.daquv.quviweb.apps.AgentAppSource;
import com.daquv.quviweb.apps.AgentAppsUnavailableException;
import com.daquv.quviweb.apps.AppBundle;
import com.daquv.quviweb.apps.AppManifest;
import com.daquv.quviweb.apps.AppPerson;
import com.daquv.quviweb.apps.AppRegistryController.AppSummary;
import com.daquv.quviweb.apps.AppVoice;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The agent's apps, from {@code GET /api/apps} (asked with the request's own headers, as the first paint is), the person's
 * marks from {@code GET /api/app-person} (same way) and {@code GET /api/app-bundles/{hash}} (asked with none — the hash is the only access check), and the person's built-in
 * roles from {@code GET /api/me} (with the request's headers). A request with no {@code Authorization} header is not asked
 * for a list or roles. What the agent could not give is not "the person has none": it is
 * thrown, and for {@link #RETRY_COOLDOWN} the agent is not asked again for that person, so an outage does not put a wait in
 * front of each of their lists. Another person is still asked for: one slow answer says nothing of the next.
 */
@Component
public class AgentAppsClient implements AgentAppSource {

    private static final Logger log = LoggerFactory.getLogger(AgentAppsClient.class);

    // Longer than one lookup may take, so a person asking again and again keeps the agent busy for less than half the time; short,
    // because the screen that waits for the whole list fills only after it.
    static final Duration RETRY_COOLDOWN = Duration.ofSeconds(10);

    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final TypeReference<Map<String, List<String>>> TOOLS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> IDS = new TypeReference<>() {
    };
    /** Not an id any Data Endpoint has (a server's ids are {@code endpoint-<hex>}). */
    private static final String UNREADABLE_DATA_ENDPOINTS = "unreadable-declaration";

    private final AgentProxySettings settings;
    private final ObjectMapper json;
    private final Clock clock;
    private final HttpClient client;
    /** The digest of a person's identity header → when the agent may be asked for them again. */
    private final Map<String, Long> retryAt = new ConcurrentHashMap<>();

    @Autowired
    public AgentAppsClient(AgentProxySettings settings, ObjectMapper json) {
        this(settings, json, Clock.systemUTC());
    }

    AgentAppsClient(AgentProxySettings settings, ObjectMapper json, Clock clock) {
        this.settings = settings;
        this.json = json;
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    @Override
    public List<AppSummary> appsFor(HttpServletRequest request) {
        // Only 401 names a person the agent does not know: they see the product's apps only.
        return ask(request, "/api/apps", status -> status == 401).map(body -> summaries(body.path("items"))).orElse(List.of());
    }

    @Override
    public AppPerson personOf(HttpServletRequest request) {
        return ask(request, "/api/app-person", AgentAppsClient::refused).map(AgentAppsClient::person).orElse(AppPerson.NONE);
    }

    @Override
    public Set<String> rolesOf(HttpServletRequest request) {
        Set<String> roles = new HashSet<>();
        // A person the agent cannot name, or whose account cannot be used now, holds no role.
        ask(request, "/api/me", AgentAppsClient::refused).ifPresent(body -> body.path("roles").forEach(role -> {
            if (role.isTextual()) {
                roles.add(role.asText());
            }
        }));
        return Set.copyOf(roles);
    }

    private static boolean refused(int status) {
        return status >= 400 && status < 500;
    }

    /** Empty when there is nobody to ask about: no agent, no identity on the request, or a status that {@code nobody} takes for one. */
    private Optional<JsonNode> ask(HttpServletRequest request, String path, IntPredicate nobody) {
        String identity = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (settings.agentUrl().isEmpty() || identity == null) {
            return Optional.empty();
        }
        String person = digest(identity);
        Long until = retryAt.get(person);
        if (until != null && clock.millis() < until) {
            throw new AgentAppsUnavailableException("the agent did not answer this person a moment ago");
        }
        try {
            HttpResponse<byte[]> answer = client.send(asPerson(request, path), HttpResponse.BodyHandlers.ofByteArray());
            if (nobody.test(answer.statusCode())) {
                return Optional.empty();
            }
            if (answer.statusCode() != 200) {
                throw failed(person, path, "answered " + answer.statusCode(), null);
            }
            return Optional.of(json.readTree(answer.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failed(person, path, "interrupted", e);
        } catch (IOException e) {
            throw failed(person, path, e.getClass().getSimpleName(), e);
        }
    }

    // The person gets a list that is not the whole meanwhile, so this is WARN, not debug.
    private AgentAppsUnavailableException failed(String person, String path, String why, Exception cause) {
        long now = clock.millis();
        retryAt.values().removeIf(until -> until <= now);
        retryAt.put(person, now + RETRY_COOLDOWN.toMillis());
        log.warn("GET {} of the agent could not be read for one person ({}) — their list says it is not the whole, and the agent is"
                + " not asked for them again for {}s", path, why, RETRY_COOLDOWN.toSeconds());
        return new AgentAppsUnavailableException("the agent could not be read: " + why, cause);
    }

    // The header is a credential: what is kept past the request is its digest.
    private static String digest(String identity) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequest asPerson(HttpServletRequest request, String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(settings.agentUrl() + path))
                .timeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .GET();
        AgentProxyHeaders.copyPersonHeaders(request, builder);
        return builder.header("Accept", "application/json").build();
    }

    @Override
    public Optional<Map<String, byte[]>> bundle(String hash) {
        if (settings.agentUrl().isEmpty()) {
            return Optional.empty();
        }
        HttpResponse<byte[]> answer;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(settings.agentUrl() + "/api/app-bundles/" + hash))
                    .timeout(Duration.ofMillis(settings.responseTimeoutMs()))
                    .header("Accept", "application/json")
                    .GET().build();
            answer = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentAppsUnavailableException("interrupted while waiting for the agent", e);
        } catch (Exception e) {
            throw new AgentAppsUnavailableException("the agent could not be asked for a bundle: " + e.getClass().getSimpleName(), e);
        }
        if (answer.statusCode() == 404) {
            return Optional.empty();
        }
        if (answer.statusCode() != 200) {
            throw new AgentAppsUnavailableException("the agent answered " + answer.statusCode() + " for a bundle");
        }
        return Optional.of(verified(hash, answer.body()));
    }

    // The hash is the bundle's content, so what the agent sent is checked against it rather than believed.
    private Map<String, byte[]> verified(String hash, byte[] body) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try {
            JsonNode node = json.readTree(body);
            JsonNode sent = node.path("files");
            if (!hash.equals(node.path("hash").asText(null)) || !sent.isObject()) {
                throw new AgentAppsUnavailableException("the agent's answer is not the bundle asked for");
            }
            sent.fields().forEachRemaining(file -> {
                if (!file.getValue().isTextual()) {
                    throw new AgentAppsUnavailableException("the agent's bundle has a file that is not text");
                }
                files.put(file.getKey(), file.getValue().asText().getBytes(StandardCharsets.UTF_8));
            });
        } catch (IOException e) {
            throw new AgentAppsUnavailableException("the agent's answer is not JSON", e);
        }
        if (!hash.equals(AppBundle.hashOf(files))) {
            log.warn("the agent's bundle does not hash to the address it was asked for — not served");
            throw new AgentAppsUnavailableException("the agent's bundle does not match its hash");
        }
        return Map.copyOf(files);
    }

    private List<AppSummary> summaries(JsonNode items) {
        List<AppSummary> apps = new ArrayList<>();
        for (JsonNode item : items) {
            String id = item.path("id").asText(null);
            String name = item.path("name").asText(null);
            String bundleHash = item.path("bundleHash").asText(null);
            if (id == null || id.isBlank() || name == null || name.isBlank() || bundleHash == null
                    || !HASH.matcher(bundleHash).matches()) {
                log.warn("an app the agent listed has no usable id, name or bundleHash — left out");
                continue;
            }
            apps.add(new AppSummary(id, name, item.path("icon").asText(null), item.path("rail").asText(null), bundleHash,
                    tools(id, item.get("tools")), dataEndpoints(id, item.get("dataEndpoints")), false,
                    item.path("madeBy").asText(null),
                    item.path("visibility").asText(null), item.path("editable").isBoolean() ? item.path("editable").asBoolean() : null,
                    item.path("byRole").asBoolean(false),
                    item.path("changedAt").asText(null), voice(item.path("voice"))));
        }
        return apps;
    }

    private static AppPerson person(JsonNode body) {
        List<AppPerson.Mark> marks = new ArrayList<>();
        for (JsonNode mark : body.path("marks")) {
            String appId = mark.path("appId").asText(null);
            if (appId != null) {
                marks.add(new AppPerson.Mark(appId, mark.path("pinned").asBoolean(false), mark.path("openedAt").asText(null),
                        mark.path("hidden").asBoolean(false), whole(mark.path("pinOrder"))));
            }
        }
        List<AppPerson.Folder> folders = new ArrayList<>();
        for (JsonNode folder : body.path("folders")) {
            String id = folder.path("id").asText(null);
            if (id != null) {
                folders.add(new AppPerson.Folder(id, folder.path("name").asText(""), texts(folder.path("appIds"))));
            }
        }
        return new AppPerson(body.path("userId").asText(null), body.path("starred").asText(null), marks, texts(body.path("picked")),
                folders, whole(body.path("recentApps")));
    }

    private static Integer whole(JsonNode number) {
        return number.isInt() ? number.intValue() : null;
    }

    private static List<String> texts(JsonNode array) {
        List<String> texts = new ArrayList<>();
        for (JsonNode item : array) {
            if (item.isTextual()) {
                texts.add(item.asText());
            }
        }
        return texts;
    }

    // The agent checked the declaration when it took the app; a shape this server cannot read calls nothing.
    private Map<String, List<String>> tools(String id, JsonNode tools) {
        if (tools == null || tools.isNull()) {
            return Map.of();
        }
        try {
            return AppManifest.declaredTools(json.convertValue(tools, TOOLS));
        } catch (IllegalArgumentException e) {
            log.warn("the tools the agent listed for app '{}' are not readable — it calls none", id);
            return Map.of();
        }
    }

    private static AppVoice voice(JsonNode voice) {
        return voice.isObject() ? new AppVoice(voice.path("name").asText(null), voice.path("tone").asText(null)) : null;
    }

    // A declaration this server cannot read is not dropped to "none", which would let the app call any Data Endpoint: the app
    // is given one id no Data Endpoint has, so its host refuses every CallDataEndpoint and ReadDataEndpoint.
    private List<String> dataEndpoints(String id, JsonNode ids) {
        if (ids == null || ids.isNull()) {
            return List.of();
        }
        try {
            return AppManifest.declaredDataEndpoints(json.convertValue(ids, IDS));
        } catch (IllegalArgumentException e) {
            log.warn("the Data Endpoints the agent listed for app '{}' are not readable — it may call none", id);
            return List.of(UNREADABLE_DATA_ENDPOINTS);
        }
    }
}
