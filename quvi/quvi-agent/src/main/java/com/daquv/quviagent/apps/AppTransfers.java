package com.daquv.quviagent.apps;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.apps.ReportConversions.DataSurface;
import com.daquv.quviagent.apps.ReportConversions.Refused;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람이 가진 앱 하나를 파일 하나로 내보내고, 그 파일 — 또는 보고서 화면이 내보낸 보고서 파일 — 을 부른 사람의 새 앱으로 가져온다.
 * 파일은 정의만 든다: manifest, 번들의 글, 번들이 부르는 그 주인의 Data Endpoint 마다 질문·쓴 그대로의 SQL·선언·쓰는지. 행·간직한 결과·
 * 주인·공유·별표·폴더는 싣지 않는다. 데이터 표면은 모두 부른 사람의 문으로 부른다.
 *
 * <p>불변식: 가져오기는 늘 새 PERSONAL 앱이고 주인은 부른 사람이다 — 이미 있는 앱을 고치거나 합치지 않는다. Data Endpoint 는 부른 사람이
 * {@code CreateDataEndpoint} 로 새로 만들고, 하나라도 만들지 못하거나 앱을 쓰지 못하면 만든 것을 지운다.
 */
@Slf4j
@Service
public class AppTransfers {

    /** 내보낸 앱 파일의 표지 — 가져오기가 이것으로 앱 파일과 보고서 파일을 가른다. */
    public static final String FORMAT = "quvi-app";
    public static final int FORMAT_VERSION = 1;
    /** 보고서 파일에는 보고서 id 가 없다 — 가져온 앱의 주소는 이 낱말에서 빈 것을 찾는다. */
    static final String IMPORTED_REPORT = "report-imported";

    private static final int REPORT_BUNDLE_VERSION = 1;
    private static final int ADDRESS_ATTEMPTS = 100;
    private static final int ID_MAX = 64;
    // 손으로 고친 파일의 짧은 id 가 번들의 아무 글자나 바꾸지 않게 한다 — 서버가 내는 id 는 endpoint-<12 hex> 다.
    private static final Pattern ENDPOINT_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    static final String ENDPOINT_TOOL_PREFIX = "ep_";

    public enum Kind { NOT_FOUND, INVALID, REFUSED, FAILED }

    /** 하지 않은 까닭 — 메시지는 모델과 사람에게 그대로 나간다. */
    public static final class Rejected extends RuntimeException {
        private final Kind kind;

        public Rejected(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }

    /**
     * @param endpointIds 정의를 실은 Data Endpoint
     * @param notCarried  번들이 부르지만 싣지 못한 것, 한 줄씩
     */
    public record Exported(String appId, String name, byte[] file, int fileCount, List<String> endpointIds,
                           List<String> notCarried) {
    }

    /** 파일의 Data Endpoint 하나 — {@code from} 은 내보낸 앱의 endpoint id 이거나 보고서 파일의 dataset 키다. */
    public record Endpoint(String from, String question, String sql, boolean writes) {
    }

    /** @param active 쓰는 endpoint 가 승인되어 바로 부를 수 있다 — 읽는 endpoint 는 늘 true */
    public record Made(String from, String endpointId, boolean writes, boolean active) {
    }

    public record Imported(String appId, String name, String address, List<Made> endpoints, List<String> leftOut) {
    }

    private record Pending(String from, String question, Map<String, Object> arguments, boolean writes) {
    }

    /** 쓰기 전에 끝낸 판정 — 카드가 무엇이 만들어지는지 이것으로 적는다. */
    public static final class Plan {
        private final ReportBundles.Source report;
        private final AppManifest manifest;
        private final Map<String, String> files;
        private final String base;
        private final AppSaves.Plan saving;
        private final List<Pending> endpoints;
        private final List<String> leftOut;

        private Plan(ReportBundles.Source report, AppManifest manifest, Map<String, String> files, String base,
                     AppSaves.Plan saving, List<Pending> endpoints, List<String> leftOut) {
            this.report = report;
            this.manifest = manifest;
            this.files = files;
            this.base = base;
            this.saving = saving;
            this.endpoints = endpoints;
            this.leftOut = leftOut;
        }

        /** 보고서 화면이 내보낸 보고서 파일이다 — 아니면 내보낸 앱 파일. */
        public boolean fromReport() {
            return report != null;
        }

        public String address() {
            return saving.id();
        }

        public String name() {
            return saving.name();
        }

        public int fileCount() {
            return saving.fileCount();
        }

        public Map<String, List<String>> tools() {
            return saving.tools();
        }

        public List<Endpoint> endpoints() {
            return endpoints.stream().map(p -> new Endpoint(p.from(), p.question(),
                    (String) p.arguments().get("sql"), p.writes())).toList();
        }

        public List<String> leftOut() {
            return leftOut;
        }
    }

    private final AppStore store;
    private final AppManifests manifests;
    private final AppSaves saves;
    private final AppLimits limits;
    private final Accounts accounts;

    AppTransfers(AppStore store, AppManifests manifests, AppSaves saves, AppLimits limits, Accounts accounts) {
        this.store = store;
        this.manifests = manifests;
        this.saves = saves;
        this.limits = limits;
        this.accounts = accounts;
    }

    /** 가져오기가 읽는 파일의 최대 바이트 — 번들 한도에 JSON 의 escape 몫을 더한다. */
    public long maxFileBytes() {
        return limits.maxBundleBytes() * 3 + (1L << 20);
    }

    /**
     * @param surface 부른 사람의 문 — 그 사람이 가진 Data Endpoint 를 읽는다
     * @throws Rejected 부른 사람이 가진 앱이 아니면 {@link Kind#NOT_FOUND} — 남이 공유한 앱, 제품·조직의 앱 포함. 번들이
     *                  부르는 Data Endpoint 를 읽지 못하면 {@link Kind#REFUSED}
     */
    public Exported export(String userId, String appId, DataSurface surface) {
        if (accounts.usable(userId).isEmpty()) {
            throw new Rejected(Kind.REFUSED, "this account cannot export an app now");
        }
        AppStore.View app = store.liveApp(appId)
                .filter(a -> userId.equals(a.ownerUserId()))
                .orElseThrow(() -> notYours(appId));
        Map<String, String> files = new TreeMap<>(store.bundleFiles(app.bundleHash()).orElseThrow(() -> notYours(appId)));
        AppManifest manifest = manifests.of(app.bundleHash()).orElseThrow(() -> notYours(appId));
        files.remove(Bundle.MANIFEST);

        ArrayNode endpoints = JsonMappers.DEFAULT.createArrayNode();
        List<String> ids = new ArrayList<>();
        List<String> notCarried = new ArrayList<>();
        List<String> dataTools = manifest.tools().getOrDefault(ReportConversions.DATA_SERVER, List.of());
        dataTools.stream().filter(t -> t.startsWith(ENDPOINT_TOOL_PREFIX)).forEach(t -> notCarried.add("the app calls "
                + "the Data Endpoint tool " + t + " by its name, which is not carried — the app's call to it fails "
                + "until a Data Endpoint of that tool name stands for the person who opens it"));
        if (!dataTools.isEmpty()) {
            JsonNode list;
            try {
                list = ReportConversions.unwrap(surface.call(ReportConversions.LIST_ENDPOINTS, Map.of()));
            } catch (Refused e) {
                throw new Rejected(Kind.REFUSED, "your Data Endpoints could not be read, so the ones the app calls "
                        + "could not be carried: " + e.getMessage());
            }
            for (JsonNode endpoint : list.path("endpoints")) {
                String id = endpoint.path("endpointId").asText("");
                if (id.isEmpty() || files.values().stream().noneMatch(text -> text.contains(id))) {
                    continue;
                }
                if (endpoint.has("owner")) {
                    notCarried.add(id + " is a Data Endpoint " + endpoint.path("owner").asText() + " shared with you — "
                            + "only its owner can carry it; the imported app reads it only for a person it is shared with");
                    continue;
                }
                endpoints.add(definition(id, endpoint));
                ids.add(id);
            }
        }

        ObjectNode root = JsonMappers.DEFAULT.createObjectNode();
        root.put("format", FORMAT);
        root.put("formatVersion", FORMAT_VERSION);
        root.put("exportedAt", Instant.now().toString());
        ObjectNode m = root.putObject("manifest");
        m.put("id", manifest.id());
        m.put("name", manifest.name());
        if (manifest.icon() != null) {
            m.put("icon", manifest.icon());
        }
        if (manifest.rail() != null) {
            m.put("rail", manifest.rail());
        }
        m.set("starters", JsonMappers.DEFAULT.valueToTree(manifest.starters()));
        m.set("tools", JsonMappers.DEFAULT.valueToTree(manifest.tools()));
        if (!manifest.dataEndpoints().isEmpty()) {
            m.set("dataEndpoints", JsonMappers.DEFAULT.valueToTree(manifest.dataEndpoints()));
        }
        if (manifest.voice() != null) {
            m.set("voice", JsonMappers.DEFAULT.valueToTree(manifest.voiceFields()));
        }
        ObjectNode bundle = root.putObject("files");
        files.forEach(bundle::put);
        root.set("dataEndpoints", endpoints);
        byte[] bytes;
        try {
            bytes = JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
        } catch (IOException e) {
            throw new IllegalStateException("the app's file could not be written", e);
        }
        return new Exported(manifest.id(), manifest.name(), bytes, files.size(), List.copyOf(ids),
                List.copyOf(notCarried));
    }

    // ListDataEndpoints 가 주인에게 내는 정의 그대로 — 다시 만들 때는 declarations 를 쓴다(schema 는 날짜의 자릿수를 잃는다).
    private static ObjectNode definition(String id, JsonNode endpoint) {
        if (!endpoint.path("sql").isTextual()) {
            throw new Rejected(Kind.REFUSED, "the SQL of your Data Endpoint " + id + " could not be read: "
                    + endpoint.path("error").asText("the data server gave no reason"));
        }
        JsonNode schema = endpoint.get("parameters");
        boolean parameters = schema != null && !schema.path("properties").isEmpty();
        if (parameters && !endpoint.path("declarations").isArray()) {
            throw new Rejected(Kind.REFUSED, "the data server did not give the parameter declarations of your Data "
                    + "Endpoint " + id + " — it is older than this server, so the endpoint could not be made again "
                    + "from the file");
        }
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.put("endpointId", id);
        out.put("question", endpoint.path("question").asText(""));
        out.put("sql", endpoint.get("sql").asText());
        if (parameters) {
            out.set("parameters", schema);
            out.set("declarations", endpoint.get("declarations"));
        }
        out.put("writes", endpoint.has("write"));
        return out;
    }

    /**
     * 파일을 읽고 쓰기 전에 알 수 있는 거절을 모두 낸다. 아무것도 부르지 않고 쓰지 않는다.
     *
     * @param file 사람이 이 대화에 올린 파일의 바이트
     * @throws Rejected 파일을 읽을 수 없거나({@link Kind#INVALID}) 빈 주소가 없을 때
     */
    public Plan planImport(String userId, byte[] file) {
        if (file.length > maxFileBytes()) {
            throw new Rejected(Kind.INVALID, "the file is larger than " + maxFileBytes() + " bytes");
        }
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(file);
        } catch (IOException e) {
            throw new Rejected(Kind.INVALID, "the file is not JSON");
        }
        if (root == null || !root.isObject()) {
            throw new Rejected(Kind.INVALID, "the file is not a JSON object");
        }
        return root.has("format") ? appPlan(userId, root) : reportPlan(userId, root);
    }

    private Plan appPlan(String userId, JsonNode root) {
        if (!FORMAT.equals(root.path("format").asText(null))) {
            throw new Rejected(Kind.INVALID, "the file's format is '" + root.path("format").asText() + "', not an app "
                    + "exported with ExportApp");
        }
        int version = root.path("formatVersion").asInt(0);
        if (version < 1 || version > FORMAT_VERSION) {
            throw new Rejected(Kind.INVALID, "the file's format version " + root.path("formatVersion")
                    + " is not one this server reads (it reads up to " + FORMAT_VERSION + ")");
        }
        JsonNode m = root.path("manifest");
        if (!m.isObject()) {
            throw new Rejected(Kind.INVALID, "the file has no manifest");
        }
        AppManifest manifest;
        try {
            manifest = AppManifest.of(text(m, "id"), text(m, "name"), text(m, "icon"), text(m, "rail"), null,
                    strings(m.get("starters")), m.get("tools"), strings(m.get("dataEndpoints")))
                    .withVoice(AppManifest.voice(m.get("voice")));
        } catch (AppRejectedException e) {
            throw new Rejected(Kind.INVALID, "the file's manifest: " + e.getMessage());
        }
        JsonNode bundle = root.path("files");
        if (!bundle.isObject() || bundle.isEmpty()) {
            throw new Rejected(Kind.INVALID, "the file holds no app files");
        }
        Map<String, String> files = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> entries = bundle.fields();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            if (!entry.getValue().isTextual()) {
                throw new Rejected(Kind.INVALID, "the file's " + entry.getKey() + " is not text — an app's files are text");
            }
            // manifest.json 은 서버가 나머지 칸에서 만든다.
            if (!entry.getKey().equals(Bundle.MANIFEST)) {
                files.put(entry.getKey(), entry.getValue().asText());
            }
        }
        List<Pending> endpoints = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode endpoint : root.path("dataEndpoints")) {
            String id = text(endpoint, "endpointId");
            if (id == null || !ENDPOINT_ID.matcher(id).matches() || !seen.add(id)) {
                throw new Rejected(Kind.INVALID, "a Data Endpoint in the file has no endpointId of 8-64 letters, digits, "
                        + "'_' or '-', or one named twice");
            }
            String sql = text(endpoint, "sql");
            if (sql == null) {
                throw new Rejected(Kind.INVALID, "Data Endpoint " + id + " in the file has no sql");
            }
            JsonNode declarations = endpoint.get("declarations");
            if (!endpoint.path("parameters").path("properties").isEmpty()
                    && (declarations == null || !declarations.isArray())) {
                throw new Rejected(Kind.INVALID, "Data Endpoint " + id + " in the file has parameters but not their "
                        + "declarations");
            }
            String question = text(endpoint, "question") != null ? text(endpoint, "question")
                    : manifest.name() + " · " + id;
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("question", question);
            arguments.put("sql", sql);
            if (declarations != null && declarations.isArray() && !declarations.isEmpty()) {
                arguments.put("parameters", declarations);
            }
            endpoints.add(new Pending(id, question, arguments, endpoint.path("writes").asBoolean(false)));
        }
        Map<String, byte[]> unchanged = encoded(files, Map.of());
        AppSaves.Plan saving = freeAddress(manifest.id(), address -> saves.planImported(userId,
                new AppSaves.Request(address, manifest.name(), null, null, null, manifest.tools()), unchanged, manifest));
        return new Plan(null, manifest, files, manifest.id(), saving, List.copyOf(endpoints), List.of());
    }

    private Plan reportPlan(String userId, JsonNode root) {
        // 보고서 화면이 내보낸 파일 그대로, 또는 ReadMyReport 의 답 — 답의 savedSqlIds 는 그 배포의 것이라 읽지 않는다.
        JsonNode bundle = root.has("bundleVersion") ? root : root.path("bundle");
        if (!bundle.path("report").isObject()) {
            throw new Rejected(Kind.INVALID, "the file is neither an app exported with ExportApp nor a report exported "
                    + "from the report screen as JSON");
        }
        if (bundle.path("bundleVersion").asInt(0) != REPORT_BUNDLE_VERSION) {
            throw new Rejected(Kind.INVALID, "the report file's version " + bundle.path("bundleVersion")
                    + " is not one this server reads");
        }
        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        data.set("bundle", bundle);
        ReportBundles.Source source;
        try {
            source = ReportBundles.read(data);
        } catch (IllegalArgumentException e) {
            throw new Rejected(Kind.INVALID, e.getMessage());
        }
        List<String> leftOut = new ArrayList<>(source.leftOut());
        if (!source.embedded().isEmpty()) {
            leftOut.add("the report's document writes through " + source.embedded().size() + " Data Endpoint"
                    + (source.embedded().size() == 1 ? "" : "s") + " of the environment it came from ("
                    + String.join(", ", source.embedded()) + "), which a report file does not carry — those writes "
                    + "fail here");
        }
        String title = source.title() == null || source.title().isBlank() ? "Imported report" : source.title().strip();
        String name = title.length() > AppManifest.NAME_MAX ? title.substring(0, AppManifest.NAME_MAX) : title;
        Map<String, String> pending = new LinkedHashMap<>();
        source.datasets().forEach(d -> pending.put(d.key(), "pending"));
        AppSaves.Plan saving = freeAddress(IMPORTED_REPORT, address -> saves.planConverted(userId,
                ReportConversions.requestOf(address, name, source, pending), source.bundle(null, pending)));
        List<Pending> endpoints = source.datasets().stream()
                .map(d -> new Pending(d.key(), d.question(), d.createArguments(), false)).toList();
        return new Plan(source, null, null, IMPORTED_REPORT, saving, endpoints, List.copyOf(leftOut));
    }

    /**
     * 판정한 것을 쓴다 — Data Endpoint 를 하나씩 만들고(SELECT 는 만들 때 한 번 돈다), 번들의 id 를 새 id 로 바꿔 앱을 저장한다.
     *
     * @param surface 부른 사람의 문 — 쓰는 Data Endpoint 를 만들면 서버가 그 사람에게 묻는다({@link DataSurface#asking})
     * @throws Rejected {@link Kind#FAILED} — 만든 Data Endpoint 는 지웠고, 지우지 못한 것은 까닭에 적었다
     */
    public Imported commitImport(String userId, Plan plan, DataSurface surface) {
        Map<String, String> made = new LinkedHashMap<>();
        List<Made> lines = new ArrayList<>();
        for (Pending pending : plan.endpoints) {
            try {
                JsonNode answer = ReportConversions.unwrap(surface.call(ReportConversions.CREATE_ENDPOINT,
                        pending.arguments()));
                String id = answer.path("endpointId").asText(null);
                if (id == null || id.isBlank()) {
                    throw new Refused("the data server answered without an endpointId");
                }
                made.put(pending.from(), id);
                boolean waiting = answer.path("confirmRequired").asBoolean(false);
                boolean writes = waiting || answer.has("approvedBy");
                if (writes && plan.fromReport()) {
                    throw new Refused("its statement changes data, and a dataset only reads");
                }
                lines.add(new Made(pending.from(), id, writes, !waiting));
            } catch (Refused e) {
                throw failed(pending.from() + " could not become a Data Endpoint: " + e.getMessage(), made, surface);
            }
        }
        AppSaves.Saved saved;
        try {
            AppSaves.Plan saving = plan.fromReport()
                    ? freeAddress(plan.base, address -> saves.planConverted(userId,
                            ReportConversions.requestOf(address, plan.name(), plan.report, made),
                            plan.report.bundle(null, made)))
                    : freeAddress(plan.base, address -> saves.planImported(userId, new AppSaves.Request(address,
                            plan.name(), null, null, null, plan.tools(), renamed(plan.manifest.dataEndpoints(), made), null),
                            encoded(plan.files, made), plan.manifest));
            saved = saves.commit(saving);
        } catch (Rejected | AppSaves.Rejected e) {
            throw failed(e.getMessage(), made, surface);
        } catch (RuntimeException e) {
            log.warn("an imported app could not be saved for '{}': {}", userId, e.toString());
            throw failed("the app could not be written", made, surface);
        }
        return new Imported(saved.id(), saved.name(), saved.address(), List.copyOf(lines), plan.leftOut);
    }

    private static Rejected failed(String reason, Map<String, String> made, DataSurface surface) {
        String left = ReportConversions.takeBack(made.values(), surface);
        return new Rejected(Kind.FAILED, reason + (left.isEmpty() ? ". Nothing was kept" : left));
    }

    // 내보낸 앱이 선언한 id 는 다시 만든 Data Endpoint 의 새 id 로 바꾼다 — 본문의 id 와 같이 움직여야 호스트가 새 id 를 연다. 다시 만들지 않은
    // id(남의 것)는 본문에서도 그대로이므로 선언에서도 그대로다.
    private static List<String> renamed(List<String> declared, Map<String, String> made) {
        return declared.stream().map(id -> made.getOrDefault(id, id)).distinct().toList();
    }

    // 앞에서부터 빈 주소 — 다른 앱이 쥔 주소는 쥔 앱을 밝히지 않는 CONFLICT 로 오고, 다음 번호로 간다.
    private static AppSaves.Plan freeAddress(String base, Function<String, AppSaves.Plan> planAt) {
        for (int n = 1; n <= ADDRESS_ATTEMPTS; n++) {
            try {
                return planAt.apply(n == 1 ? base : suffixed(base, n));
            } catch (AppSaves.Rejected e) {
                if (e.kind() != AppSaves.Kind.CONFLICT) {
                    throw new Rejected(e.kind() == AppSaves.Kind.FORBIDDEN ? Kind.REFUSED : Kind.INVALID, e.getMessage());
                }
            }
        }
        throw new Rejected(Kind.FAILED, "no free address was found from /app/" + base + " to /app/"
                + suffixed(base, ADDRESS_ATTEMPTS));
    }

    static String suffixed(String base, int n) {
        String tail = "-" + n;
        return (base.length() + tail.length() > ID_MAX ? base.substring(0, ID_MAX - tail.length()) : base) + tail;
    }

    // 함정: 내보낸 id 를 글 그대로 바꾼다 — 앱의 코드가 endpoint 를 id 로 부르므로(QAP-I12) 그 밖에 id 가 사는 곳을 알 수 없다.
    private static Map<String, byte[]> encoded(Map<String, String> files, Map<String, String> replaced) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        files.forEach((path, text) -> {
            String content = text;
            for (Map.Entry<String, String> id : replaced.entrySet()) {
                content = content.replace(id.getKey(), id.getValue());
            }
            try {
                out.put(path, Bundle.encodeText(path, content));
            } catch (AppRejectedException e) {
                throw new Rejected(Kind.INVALID, e.getMessage());
            }
        });
        return out;
    }

    private static Rejected notYours(String appId) {
        return new Rejected(Kind.NOT_FOUND, "you have no app at /app/" + appId + " — only an app you own is exported; "
                + "copy an app shared with you, or one the product or your organization provides, to export the copy");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private static List<String> strings(JsonNode node) {
        if (node == null || !node.isArray()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        node.forEach(v -> out.add(v.asText()));
        return out;
    }
}
