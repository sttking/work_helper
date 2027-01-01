package com.daquv.quviagent.apps;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.contract.AppsApi.AppInput;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 올라온 앱 본문을 번들로 — 조직 앱의 게시({@code /api/apps})와 마켓의 앱이 같은 검사·같은 번들 저장을 쓴다. 번들은 해시로 불변이라
 * 누가 올렸든 같은 내용이면 같은 번들이다.
 */
@Component
public class AppUploads {

    /** 저장한 번들과 그 manifest 의 이름표. */
    public record Uploaded(String hash, String name, String icon, String rail, int fileCount, long totalBytes) {
    }

    /** 번들 manifest 의 이름표 — 목록이 번들을 읽지 않고 그린다. */
    public record Shown(String name, String icon, String rail) {
    }

    private final AppStore store;
    private final AppLimits limits;
    private final ObjectMapper json;
    private final AppManifests manifests;

    AppUploads(AppStore store, AppLimits limits, ObjectMapper json, AppManifests manifests) {
        this.store = store;
        this.limits = limits;
        this.json = json;
        this.manifests = manifests;
    }

    /**
     * 본문을 읽어 번들을 저장한다. 마켓의 앱은 보일 사람을 고른 사람이 정하므로 {@code needs} 를 받지 않는다.
     *
     * @param id 본문에 id 가 있으면 이것과 같아야 한다
     * @throws AppRejectedException 본문이 앱 하나로 읽히지 않을 때 — 메시지는 한 줄이다
     */
    public Uploaded upload(String id, JsonNode raw, boolean needsAllowed) {
        Prepared prepared = checked(id, raw, needsAllowed);
        store.putBundle(prepared.bundle());
        AppManifest m = prepared.manifest();
        return new Uploaded(prepared.bundle().hash(), m.name(), m.icon(), m.rail(), prepared.bundle().files().size(),
                prepared.bundle().totalBytes());
    }

    /** {@link #upload} 가 저장할 파일마다 그 글 — 같은 검사를 하고 아무것도 쓰지 않는다. */
    public Map<String, String> filesOf(String id, JsonNode raw, boolean needsAllowed) {
        return checked(id, raw, needsAllowed).bundle().files();
    }

    private Prepared checked(String id, JsonNode raw, boolean needsAllowed) {
        AppInput body = input(raw);
        if (body.id() != null && !body.id().equals(id)) {
            throw new AppRejectedException("id in the body must equal the app's name");
        }
        if (!needsAllowed && body.needs() != null && !body.needs().isNull()) {
            throw new AppRejectedException("a market app has no needs — the people who pick it see it");
        }
        return prepare(id, body);
    }

    /**
     * 이 사람이 주인인 앱의 지금 번들을 다른 주소의 앱으로 저장한다 — 원래 앱은 그대로다. manifest 의 {@code tools}·{@code dataEndpoints}·
     * {@code voice} 는 따라가고 {@code needs} 는 두지 않는다. 이 사람이 주인인 앱이 아니면(공유받은 앱 포함) 빈 것이다.
     */
    public Optional<Uploaded> uploadOwned(String userId, String appId, String name) {
        return store.liveApp(appId).filter(app -> userId.equals(app.ownerUserId())).flatMap(app -> {
            Optional<Map<String, String>> files = store.bundleFiles(app.bundleHash());
            Optional<AppManifest> source = manifests.of(app.bundleHash());
            if (files.isEmpty() || source.isEmpty()) {
                return Optional.empty();
            }
            AppManifest m = source.get();
            Prepared prepared = withManifest(files.get(), new AppManifest(name, m.name(), m.icon(), m.rail(), null,
                    m.starters(), m.tools(), m.dataEndpoints(), m.voice()));
            store.putBundle(prepared.bundle());
            return Optional.of(new Uploaded(prepared.bundle().hash(), m.name(), m.icon(), m.rail(),
                    prepared.bundle().files().size(), prepared.bundle().totalBytes()));
        });
    }

    /** @throws AppRejectedException 이름이 앱 주소의 낱말 꼴이 아닐 때 */
    public static void requireAppName(String name) {
        if (name == null || !AppManifest.ID.matcher(name).matches() || name.equals(Bundle.KIT_DIR)) {
            throw new AppRejectedException("an app's name is 1-64 letters, digits, '_' or '-' (not '" + Bundle.KIT_DIR
                    + "')");
        }
    }

    /** 읽지 못한 번들은 빈 것이다. */
    public Optional<Shown> shown(String hash) {
        try {
            return manifests.of(hash).map(m -> new Shown(m.name(), m.icon(), m.rail()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** 번들의 파일마다 그 글 — 그런 번들이 없으면 빈 것이다. */
    public Optional<Map<String, String>> files(String hash) {
        return store.bundleFiles(hash);
    }

    /** 살아 있는 조직 앱이 이 id 를 쓰는가 — 대소문자를 가리지 않는다(한 사람의 앱 칸에서 주소가 겹쳐 보이지 않게). */
    public boolean organizationHas(String id) {
        String key = id.toLowerCase(Locale.ROOT);
        return store.liveApps().stream().anyMatch(a -> a.id().toLowerCase(Locale.ROOT).equals(key));
    }

    // 숫자·불리언을 글자로 받아 주는 Jackson 의 기본 강제 변환을 쓰지 않는다 — 글이 아닌 값은 거절한다.
    AppInput input(JsonNode raw) {
        if (raw == null || !raw.isObject()) {
            throw new AppRejectedException("body must be an object");
        }
        for (String field : List.of("id", "name", "icon", "rail")) {
            JsonNode value = raw.get(field);
            if (value != null && !value.isNull() && !value.isTextual()) {
                throw new AppRejectedException(field + " must be a string");
            }
        }
        AppManifest.strings(raw, "starters");
        AppManifest.strings(raw, "dataEndpoints");
        JsonNode files = raw.get("files");
        if (files != null && !files.isNull()) {
            if (!files.isObject()) {
                throw new AppRejectedException("files must be an object");
            }
            files.fields().forEachRemaining(file -> {
                if (!file.getValue().isTextual()) {
                    throw new AppRejectedException(file.getKey() + " must be text");
                }
            });
        }
        try {
            return json.treeToValue(raw, AppInput.class);
        } catch (IOException e) {
            throw new AppRejectedException("body is not of the expected shape");
        }
    }

    record Prepared(AppManifest manifest, Bundle bundle) {
    }

    private static String copySuffix() {
        return Words.say("app.copySuffix");
    }

    /** 번들의 사본 — 새 id 의 manifest 로 다시 쓰고, 이름이 겹쳐 보이지 않게 덧붙이며, 보임 조건은 두지 않는다. */
    Prepared copyOf(Map<String, String> files, AppManifest source, String newId) {
        String base = source.name();
        String name = (base.length() > AppManifest.NAME_MAX - copySuffix().length()
                ? base.substring(0, AppManifest.NAME_MAX - copySuffix().length()) : base) + copySuffix();
        // of() 가 id·이름을 검사하고, 읽어 온 tools·dataEndpoints 는 이미 검사된 값이라 그대로 싣는다.
        AppManifest checked = AppManifest.of(newId, name, source.icon(), source.rail(), null, source.starters(), null);
        AppManifest manifest = new AppManifest(checked.id(), checked.name(), checked.icon(), checked.rail(), null,
                checked.starters(), source.tools(), source.dataEndpoints(), source.voice());
        Map<String, byte[]> raw = new LinkedHashMap<>();
        files.forEach((path, content) -> {
            if (!path.equals(Bundle.MANIFEST)) {
                raw.put(path, Bundle.encodeText(path, content));
            }
        });
        raw.put(Bundle.MANIFEST, manifest.toBytes(json));
        return new Prepared(manifest, Bundle.of(raw, limits));
    }

    /** manifest 만 바꾼 번들 — 나머지 파일은 그대로다. */
    Prepared withManifest(Map<String, String> files, AppManifest manifest) {
        Map<String, byte[]> raw = new LinkedHashMap<>();
        files.forEach((path, content) -> raw.put(path, Bundle.encodeText(path, content)));
        raw.put(Bundle.MANIFEST, manifest.toBytes(json));
        return new Prepared(manifest, Bundle.of(raw, limits));
    }

    Prepared prepare(String id, AppInput body) {
        return prepare(id, body, List.of());
    }

    /** @param currentDataEndpoints 본문이 {@code dataEndpoints} 를 말하지 않으면 그대로 둘, 그 앱이 지금 선언한 것 */
    Prepared prepare(String id, AppInput body, List<String> currentDataEndpoints) {
        JsonNode needs = body.needs();
        if (needs != null && !needs.isNull() && !needs.isObject()) {
            throw new AppRejectedException("needs must be an object");
        }
        AppManifest manifest = AppManifest.of(id, body.name(), body.icon(), body.rail(), needs, body.starters(),
                body.tools(), body.dataEndpoints() != null ? body.dataEndpoints() : currentDataEndpoints)
                .withVoice(AppManifest.voice(body.voice()));
        if (body.files() == null) {
            throw new AppRejectedException("files is required");
        }
        Map<String, byte[]> raw = new LinkedHashMap<>();
        body.files().forEach((path, content) -> {
            if (content == null) {
                throw new AppRejectedException(path + " has no content");
            }
            raw.put(path, Bundle.encodeText(path, content));
        });
        if (raw.containsKey(Bundle.MANIFEST)) {
            throw new AppRejectedException(Bundle.MANIFEST + " is made by the server from the other fields");
        }
        raw.put(Bundle.MANIFEST, manifest.toBytes(json));
        return new Prepared(manifest, Bundle.of(raw, limits));
    }
}
