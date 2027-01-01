package com.daquv.quviagent.apps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 보고서 하나의 정의({@code ReadMyReport} 의 답)를 앱 번들의 파일과 dataset 마다의 Data Endpoint 정의로 읽는다. 아무것도 부르지 않고
 * 쓰지도 않는다.
 *
 * <p>보기 파일은 보고서 화면이 한 문서로 합치던 그대로 번들에 둔다 — {@code index.html} 이 골격이고, {@code styles.css} 는 머리 맨 앞,
 * {@code data/*.js} 다음 {@code ui/*.js} 가(각각 이름순) 본문 끝에 선다. 보고서 화면이 머리 맨 앞에 심던 데이터 길과 차트 키트의
 * 자리에는 공유 {@code _kit/} 의 호환 층과 차트 키트가 서고, 보고서 화면이 문서 둘레에 두던 갱신·공유하기는 {@code _kit/} 의 동작 줄이
 * 맡는다. 번들은 {@code _kit/} 을 통째로 든다.
 */
final class ReportBundles {

    /** 앱의 dataset 번호 → 그것을 읽는 Data Endpoint — 공유 {@code _kit/} 의 호환 층이 문서의 dataset 읽기를 이 표로 부른다. */
    static final String DATASETS_FILE = "report-datasets.js";
    static final String DATASETS_GLOBAL = "__quviReport";
    /** 문서의 dataset 읽기와 박힌 쓰기에 답한다 — {@link #DATASETS_FILE} 바로 뒤, 보고서의 어떤 script 보다 앞에 서야 한다. */
    static final String COMPAT_FILE = Bundle.KIT_DIR + "/report-compat.js";
    static final String CHART_JS_FILE = Bundle.KIT_DIR + "/vendor/chart.umd.min.js";
    static final String CHART_KIT_FILE = Bundle.KIT_DIR + "/report-kit.js";
    /** 갱신·공유하기의 줄 — 호환 층이 건네는 손을 보고서의 script 보다 먼저 받아야 해서 호환 층·화면 읽기 바로 뒤에 선다. */
    static final String ACTIONS_FILE = Bundle.KIT_DIR + "/report-actions.js";
    static final String ACTIONS_STYLE_FILE = Bundle.KIT_DIR + "/report-actions.css";
    /** 동작 줄이 PPT 로 담을 화면을 읽는다. */
    static final String LAYOUT_FILE = Bundle.KIT_DIR + "/report-layout.js";
    /** 제품이 싣는 글꼴의 {@code @font-face} — 파일은 번들이 아니라 호스트가 낸다(번들은 글만 든다). 보고서가 그 글꼴을 부를 때만 건다. */
    static final String FONTS_FILE = Bundle.KIT_DIR + "/report-fonts.css";
    /**
     * 보고서 화면이 받던 그대로의 문서 하나(VFS 를 합친 것, inline script 그대로) — HTML 내려받기가 이것을 보낸다. 앱은 제 파일을 글로
     * 읽을 수 없어({@code connect-src 'none'}) 글을 담은 script 로 두고, 동작 줄이 HTML 을 고를 때만 싣는다.
     */
    static final String DOCUMENT_FILE = "report-document.js";
    static final String DOCUMENT_GLOBAL = "__quviReportDocument";

    /** {@link #FONTS_FILE} 가 선언하는 가족 이름(소문자) — 둘은 같아야 한다. */
    static final Set<String> SHIPPED_FONTS = Set.of("pretendard", "pretendard variable", "jetbrains mono");
    // 보는 사람의 기기에 있는 글꼴과 CSS 의 일반 이름 — 보고서 화면도 배포 글꼴 폴더가 아니라 보는 사람의 기기에서 가져왔으니 옮겨서 잃는 것이 없다.
    private static final Set<String> SYSTEM_FONTS = Set.of(
            "serif", "sans-serif", "monospace", "cursive", "fantasy", "system-ui", "ui-serif", "ui-sans-serif",
            "ui-monospace", "ui-rounded", "emoji", "math", "fangsong", "inherit", "initial", "unset", "revert",
            "revert-layer", "-apple-system", "blinkmacsystemfont", "apple sd gothic neo", "applegothic", "malgun gothic",
            "segoe ui", "helvetica", "helvetica neue", "arial", "tahoma", "verdana", "times new roman", "georgia",
            "courier new", "consolas", "monaco", "menlo", "sf mono", "dotum", "gulim", "batang");
    // 보고서 화면이 배포 글꼴을 싣던 규칙과 같다 — 문서 어디의 font-family 선언이든(<style>·style 속성·글 안의 문자열).
    private static final String FONT_NAME = "(?:\"[^\"<>]*\"|'[^'<>]*'|[^;}{\"'<>,]+)";
    private static final Pattern FONT_FAMILY_DECL = Pattern.compile(
            "font-family\\s*:\\s*(" + FONT_NAME + "(?:\\s*,\\s*" + FONT_NAME + ")*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FONT_FAMILY_NAME = Pattern.compile("\"([^\"]*)\"|'([^']*)'|([^,\"']+)");
    private static final String INDEX = "index.html";
    private static final String STYLES = "styles.css";
    private static final String MINIMAL_BASE =
            "<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n<meta charset=\"UTF-8\">\n</head>\n<body>\n</body>\n</html>";
    private static final TypeReference<LinkedHashMap<String, String>> FILE_MAP = new TypeReference<>() { };
    // <head> 여는 태그만 — <head[^>]*> 는 <header> 에도 걸린다.
    private static final Pattern HEAD_OPEN_TAG = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    // 보고서 화면은 문서가 Chart.js 를 어디서 부르든 제 사본으로 바꿔 실었다 — 앱의 CSP 는 바깥 script 를 막는다.
    private static final Pattern CHART_JS_TAG = Pattern.compile(
            "<script\\b[^>]*\\bsrc=[\"'][^\"']*/chart(?:\\.umd)?(?:\\.min)?\\.js(?:\\?[^\"']*)?[\"'][^>]*></script>",
            Pattern.CASE_INSENSITIVE);
    // 문서가 제 데이터 스크립트로 품은 Data Endpoint — 저장된 보고서에 남은 세 모양(지금·대입·개명 전)의 머리.
    private static final List<String> EMBEDDED_PREFIXES = List.of(
            "<script>window.quvi=Object.assign(window.quvi||{},{endpoints:",
            "<script>window.quvi={endpoints:",
            "<script>window.quvi={queries:");

    /**
     * dataset 하나를 읽는 Data Endpoint — {@code CreateDataEndpoint} 의 인자가 된다. {@code label}·{@code columnMetadata} 는 보고서
     * 화면이 행과 함께 문서에 주던 것이고, 없으면 null 이다.
     */
    record Dataset(int index, String question, String sql, ArrayNode parameters, String label, String columnMetadata,
                   Long savedSqlId) {

        Dataset(int index, String question, String sql, ArrayNode parameters, String label, String columnMetadata) {
            this(index, question, sql, parameters, label, columnMetadata, null);
        }

        String key() {
            return "dataset_" + index;
        }

        Map<String, Object> createArguments() {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("question", question);
            // Saved SQL 이 있으면 그것을 이름으로 준다 — 문장·파라미터·저장된 DB Source 를 quvi-data 가 그 기록에서 읽는다. 문장을 건네면
            // 새 endpoint 의 DB Source 가 문장의 테이블로 다시 유도되어, 소스가 여럿인 Universe 에서 보고서와 다른 곳으로 갈 수 있다.
            if (savedSqlId != null) {
                args.put("savedSqlId", savedSqlId);
                return args;
            }
            args.put("sql", sql);
            if (parameters != null && !parameters.isEmpty()) {
                args.put("parameters", parameters);
            }
            return args;
        }
    }

    /**
     * @param files    번들에 들어갈 보기 파일 — {@link #DATASETS_FILE} 와 {@code _kit/} 만 빠졌다
     * @param embedded 문서가 품은 Data Endpoint 의 id — 호환 층이 {@code quvi.write} 로 부르는 것은 이것뿐이다
     * @param leftOut  옮기지 못한 것, 사람에게 보일 한 줄씩
     */
    record Source(String title, Map<String, String> files, List<Dataset> datasets, List<String> embedded,
                  List<String> leftOut) {

        /** 읽는 dataset 이 있거나 문서가 쓰기를 품었다 — 앱이 Data Endpoint 를 부른다. */
        boolean callsEndpoints() {
            return !datasets.isEmpty() || !embeddedIds().isEmpty();
        }

        /**
         * 문서가 품은 것 가운데 Data Endpoint 의 id 일 수 있는 글 — 호환 층이 쓰기로 부르는 것은 이것뿐이다. 품은 것은 문서의 글이라
         * id 꼴이 아닐 수도 있고, 그런 글은 어떤 endpoint 도 가리키지 못한다.
         */
        List<String> embeddedIds() {
            return embedded.stream().filter(AppManifest::isDataEndpointId).distinct().toList();
        }

        /**
         * 이 앱의 manifest 가 {@code CallDataEndpoint}·{@code ReadDataEndpoint} 로 부를 수 있다고 선언하는 id — 만든 Data Endpoint 와 문서가 품은 쓰기. 선언이
         * 호스트가 지키는 문이므로, 호환 층이 부를 수 있는 것 전부가 여기 있어야 하고 그보다 넓지 않아야 한다.
         *
         * @param endpoints dataset 키 → 만든 Data Endpoint 의 id
         */
        List<String> dataEndpointIds(Map<String, String> endpoints) {
            Set<String> ids = new LinkedHashSet<>();
            datasets.forEach(d -> {
                String id = endpoints.get(d.key());
                if (id != null) {
                    ids.add(id);
                }
            });
            ids.addAll(embeddedIds());
            return List.copyOf(ids);
        }

        /**
         * @param reportId  옮긴 보고서 — 다른 배포에서 내보낸 보고서 파일을 가져온 것이면 null
         * @param endpoints dataset 키({@code dataset_N}) → 만든 Data Endpoint 의 id
         */
        Map<String, byte[]> bundle(Long reportId, Map<String, String> endpoints) {
            Map<String, byte[]> out = new LinkedHashMap<>();
            files.forEach((path, text) -> out.put(path, text.getBytes(StandardCharsets.UTF_8)));
            out.put(DATASETS_FILE, datasetsScript(reportId, title, endpoints, datasets, embedded)
                    .getBytes(StandardCharsets.UTF_8));
            AppKit.files().forEach((path, bytes) -> out.put(Bundle.KIT_DIR + "/" + path, bytes));
            return out;
        }
    }

    private ReportBundles() {
    }

    /**
     * @param data {@code ReadMyReport} 의 {@code data}
     * @throws IllegalArgumentException 정의를 읽을 수 없을 때 — 메시지가 결과의 까닭이 된다
     */
    static Source read(JsonNode data) {
        JsonNode report = data.path("bundle").path("report");
        if (!report.isObject()) {
            throw new IllegalArgumentException("the report's definition has no report block");
        }
        for (String kitFile : List.of(COMPAT_FILE, ACTIONS_FILE, ACTIONS_STYLE_FILE, CHART_JS_FILE, CHART_KIT_FILE,
                LAYOUT_FILE, FONTS_FILE)) {
            if (!AppKit.files().containsKey(kitFile.substring(Bundle.KIT_DIR.length() + 1))) {
                throw new IllegalArgumentException("this server was built without the shared " + kitFile
                        + ", so a report cannot run as an app here");
            }
        }
        JsonNode text = report.path("textFields");
        String title = report.path("title").asText("");
        List<String> leftOut = new ArrayList<>();
        Map<String, JsonNode> bookmarks = new LinkedHashMap<>();
        data.path("bundle").path("bookmarks").forEach(b -> bookmarks.put(b.path("placeholder").asText(""), b));
        JsonNode savedSqlIds = data.path("savedSqlIds");
        List<Dataset> datasets = datasets(title, report, text, bookmarks, leftOut).stream()
                .map(d -> withSavedSql(d, report, text, bookmarks, savedSqlIds)).toList();
        Map<String, String> vfs = vfsOf(text.path("templateSource").asText(null));
        List<String> embedded = embeddedEndpointIds(vfs.get(INDEX));
        Map<String, String> files = viewFiles(vfs, leftOut);
        return new Source(title, files, datasets, embedded, leftOut);
    }

    // 읽은 dataset 이 Saved SQL 에서 왔으면 그 id 를 단다 — 번들의 placeholder 를 ReadMyReport 의 savedSqlIds 로 푼다.
    // 문장을 그 Saved SQL 에서 읽은 dataset 만이다 — 문장이 빈 Saved SQL 은 dataset 의 칸에서 읽었으니 그대로 둔다.
    private static Dataset withSavedSql(Dataset dataset, JsonNode report, JsonNode text, Map<String, JsonNode> bookmarks,
                                        JsonNode savedSqlIds) {
        String placeholder = placeholderOf(dataset.index(), report, text);
        JsonNode bookmark = placeholder == null ? null : bookmarks.get(placeholder);
        if (bookmark == null || firstText(bookmark.path("sqlTemplate").asText(""),
                bookmark.path("originalSql").asText("")).isBlank()) {
            return dataset;
        }
        JsonNode id = savedSqlIds.get(placeholder);
        if (id == null || !id.canConvertToLong() || id.asLong() <= 0) {
            return dataset;
        }
        return new Dataset(dataset.index(), dataset.question(), dataset.sql(), dataset.parameters(), dataset.label(),
                dataset.columnMetadata(), id.asLong());
    }

    private static String placeholderOf(int index, JsonNode report, JsonNode text) {
        JsonNode list = parse(text.path("datasetsJson").asText(null));
        if (list != null && list.isArray() && !list.isEmpty()) {
            JsonNode ds = index < list.size() ? list.get(index) : null;
            return ds != null && ds.path("bookmarkId").isTextual() ? ds.path("bookmarkId").asText() : null;
        }
        String flat = report.path("bookmarkPlaceholder").asText("");
        return flat.isEmpty() ? null : flat;
    }

    /**
     * dataset 번호마다 그것이 무엇을 읽는가 — Saved SQL 이면 그 id, 아니면 문장, 대화 첨부면 그렇다는 표시. 두 정의의 dataset 이 같은지
     * 견주는 데만 쓴다. 지운 자리와 읽을 것이 없는 자리는 없다.
     *
     * @param datasetsJson   {@code datasetsJson} 글 — 비었으면 행의 칸({@code flatBookmark}·{@code flatSql})이 dataset 하나다
     * @param flatBookmark   행의 Saved SQL — 내보낸 번들의 placeholder 이거나 id. 없으면 null
     * @param savedSqlIds    placeholder → Saved SQL id ({@code ReadMyReport} 의 {@code savedSqlIds})
     */
    static Map<Integer, String> datasetIdentities(String datasetsJson, String flatBookmark, String flatSql,
                                                  JsonNode savedSqlIds) {
        Map<Integer, String> out = new TreeMap<>();
        JsonNode list = parse(datasetsJson);
        if (list != null && list.isArray() && !list.isEmpty()) {
            for (int i = 0; i < list.size(); i++) {
                JsonNode ds = list.get(i);
                if (ds == null || ds.isNull()) {
                    continue;
                }
                String identity = ds.path("fromAttachment").asBoolean(false) ? "attachment"
                        : identity(ds.path("bookmarkId"), ds.path("sqlQuery").asText(""), savedSqlIds);
                if (identity != null) {
                    out.put(i, identity);
                }
            }
            return out;
        }
        JsonNode bookmark = flatBookmark == null ? null : JsonMappers.DEFAULT.getNodeFactory().textNode(flatBookmark);
        String identity = identity(bookmark, flatSql == null ? "" : flatSql, savedSqlIds);
        if (identity != null) {
            out.put(0, identity);
        }
        return out;
    }

    private static String identity(JsonNode bookmark, String sql, JsonNode savedSqlIds) {
        if (bookmark != null && bookmark.canConvertToLong() && bookmark.asLong() > 0) {
            return "saved:" + bookmark.asLong();
        }
        if (bookmark != null && bookmark.isTextual() && !bookmark.asText().isBlank()) {
            JsonNode id = savedSqlIds.get(bookmark.asText());
            if (id != null && id.canConvertToLong()) {
                return "saved:" + id.asLong();
            }
            if (bookmark.asText().length() <= 18 && bookmark.asText().chars().allMatch(Character::isDigit)) {
                return "saved:" + Long.parseLong(bookmark.asText());
            }
        }
        return sql.isBlank() ? null : "sql:" + sql.strip();
    }

    // ===== dataset =====

    private static List<Dataset> datasets(String title, JsonNode report, JsonNode text, Map<String, JsonNode> bookmarks,
                                          List<String> leftOut) {
        List<Dataset> out = new ArrayList<>();
        JsonNode list = parse(text.path("datasetsJson").asText(null));
        if (list != null && list.isArray() && !list.isEmpty()) {
            for (int i = 0; i < list.size(); i++) {
                JsonNode ds = list.get(i);
                // 지운 dataset 의 빈자리다 — 뒤의 번호는 그대로다(문서가 번호로 부른다).
                if (ds == null || ds.isNull()) {
                    continue;
                }
                Dataset made = dataset(i, title, ds, bookmarks, leftOut);
                if (made != null) {
                    out.add(made);
                }
            }
            return out;
        }
        // 목록이 비어 있는 옛 보고서는 행의 칸에 dataset 하나를 두었다.
        String placeholder = report.path("bookmarkPlaceholder").asText("");
        String flatSql = text.path("sqlQuery").asText("");
        if (!placeholder.isEmpty() || !flatSql.isBlank()) {
            ObjectNode flat = JsonMappers.DEFAULT.createObjectNode();
            if (!placeholder.isEmpty()) {
                flat.put("bookmarkId", placeholder);
            }
            flat.put("sqlQuery", flatSql);
            flat.put("userQuestion", report.path("userQuestion").asText(""));
            if (text.path("columnMetadata").isTextual()) {
                flat.put("columnMetadata", text.path("columnMetadata").asText());
            }
            Dataset made = dataset(0, title, flat, bookmarks, leftOut);
            if (made != null) {
                out.add(made);
            }
        }
        return out;
    }

    private static Dataset dataset(int index, String title, JsonNode ds, Map<String, JsonNode> bookmarks,
                                   List<String> leftOut) {
        String key = "dataset_" + index;
        if (ds.path("fromAttachment").asBoolean(false)) {
            leftOut.add(key + " reads a file attached in a conversation, not a query — it has no Data Endpoint, so the "
                    + "app shows no rows for it");
            return null;
        }
        String question = firstText(ds.path("userQuestion").asText(""), ds.path("datasetName").asText(""));
        String label = ds.path("label").isTextual() ? ds.path("label").asText() : null;
        String columnMetadata = ds.path("columnMetadata").isTextual() ? ds.path("columnMetadata").asText() : null;
        JsonNode bookmark = ds.path("bookmarkId").isTextual() ? bookmarks.get(ds.path("bookmarkId").asText()) : null;
        if (bookmark != null) {
            String sql = firstText(bookmark.path("sqlTemplate").asText(""), bookmark.path("originalSql").asText(""));
            if (!sql.isBlank()) {
                return new Dataset(index, questionOf(firstText(bookmark.path("originalQuestion").asText(""), question),
                        title, key), sql, parameters(bookmark.path("formatFieldsJson").asText(null), key), label,
                        columnMetadata);
            }
        }
        String sql = ds.path("sqlQuery").asText("");
        if (sql.isBlank()) {
            leftOut.add(key + " has no query, so the app shows no rows for it");
            return null;
        }
        return new Dataset(index, questionOf(question, title, key), sql, null, label, columnMetadata);
    }

    /**
     * Saved SQL 의 저장 모양(format field)을 {@code CreateDataEndpoint} 의 {@code parameters} 로 — quvi-data 가 번들의 Saved SQL 을
     * 검사할 때 읽는 모양과 같다. 서버가 매번 계산하는 {@code SERVER_RELATIVE} 항목은 선언이 아니라 자리의 날짜식이라 넘기지 않는다.
     */
    static ArrayNode parameters(String formatFieldsJson, String key) {
        JsonNode stored = parse(formatFieldsJson);
        if (stored != null && stored.isObject() && stored.path("fields").isArray()) {
            stored = stored.get("fields");
        }
        if (stored == null || !stored.isArray() || stored.isEmpty()) {
            return null;
        }
        ArrayNode out = JsonMappers.DEFAULT.createArrayNode();
        for (JsonNode node : stored) {
            JsonNode type = node.get("type");
            if (type == null || type.isNull() || "SERVER_RELATIVE".equals(type.asText())) {
                continue;
            }
            ObjectNode p = out.addObject();
            p.put("name", node.path("fieldName").asText(node.path("name").asText(null)));
            p.put("type", type.asText());
            String original = node.path("originalValue").asText(null);
            if ("DATE_RANGE".equals(type.asText()) && original != null && parse(original) != null) {
                p.set("default", parse(original));
            } else if ("INTEGER".equals(type.asText()) && original != null && original.strip().matches("-?\\d{1,18}")) {
                p.put("default", Long.parseLong(original.strip()));
            } else {
                p.put("default", original);
            }
            for (String bound : List.of("values", "min", "max", "maxLength")) {
                if (node.has(bound)) {
                    p.set(bound, node.get(bound));
                }
            }
        }
        if (out.isEmpty()) {
            return null;
        }
        return out;
    }

    private static String questionOf(String question, String title, String key) {
        if (!question.isBlank()) {
            return question.strip();
        }
        return (title.isBlank() ? "Report" : title.strip()) + " · " + key;
    }

    private static String firstText(String a, String b) {
        return a != null && !a.isBlank() ? a : b == null ? "" : b;
    }

    // ===== 보기 파일 =====

    private static Map<String, String> vfsOf(String templateSource) {
        Map<String, String> vfs = new TreeMap<>();
        if (templateSource != null && !templateSource.isBlank()) {
            String trimmed = templateSource.strip();
            Map<String, String> parsed = trimmed.startsWith("{") ? parseFiles(trimmed) : null;
            if (parsed != null) {
                parsed.forEach((path, content) -> {
                    if (path != null && content != null) {
                        vfs.put(path, content);
                    }
                });
            } else {
                vfs.put(INDEX, templateSource);
            }
        }
        return vfs;
    }

    private static Map<String, String> viewFiles(Map<String, String> vfs, List<String> leftOut) {
        if (vfs.keySet().stream().anyMatch(p -> p.equals(Bundle.KIT_DIR) || p.startsWith(Bundle.KIT_DIR + "/"))) {
            throw new IllegalArgumentException("the report has a file under " + Bundle.KIT_DIR + "/, where the app keeps "
                    + "the shared files");
        }
        for (String reserved : List.of(DATASETS_FILE, DOCUMENT_FILE, ReportScripts.HANDLERS_FILE)) {
            if (vfs.containsKey(reserved)) {
                throw new IllegalArgumentException("the report has a file named " + reserved + ", which the app needs for "
                        + "its own use");
            }
        }
        if (vfs.keySet().stream().anyMatch(p -> p.startsWith(ReportScripts.INLINE_PREFIX))) {
            throw new IllegalArgumentException("the report has a file whose name starts with " + ReportScripts.INLINE_PREFIX
                    + ", which the app needs for its own use");
        }
        String base = vfs.getOrDefault(INDEX, "");
        ReportScripts.Moved moved = ReportScripts.move(base.isBlank() ? MINIMAL_BASE : base);
        leftOut.addAll(moved.leftOut());

        // 보고서 화면이 머리 맨 앞에 심던 순서 — 데이터 길이 먼저, 그다음 Chart.js 와 차트 키트(키트는 window.quvi 에 더해 쓴다).
        // 화면 읽기와 동작 줄은 호환 층 바로 뒤다 — 동작 줄이 호환 층의 손을 보고서의 어떤 script 보다 먼저 받는다.
        StringBuilder head = new StringBuilder();
        for (String planted : List.of(DATASETS_FILE, COMPAT_FILE, LAYOUT_FILE, ACTIONS_FILE, CHART_JS_FILE,
                CHART_KIT_FILE)) {
            head.append("<script src=\"").append(planted).append("\"></script>\n");
        }
        FontNames fonts = fontsNamed(vfs.values());
        if (!fonts.shipped().isEmpty()) {
            head.append("<link rel=\"stylesheet\" href=\"").append(FONTS_FILE).append("\">\n");
        }
        fonts.notShipped().forEach(name -> leftOut.add("font " + name + " is not one the product ships, so the app draws "
                + "its text in the next font the report's list names"));
        String styles = vfs.get(STYLES);
        if (styles != null && !styles.isBlank()) {
            head.append("<link rel=\"stylesheet\" href=\"").append(STYLES).append("\">\n");
        }
        StringBuilder body = new StringBuilder();
        if (moved.handlers() != null) {
            body.append("<script src=\"").append(ReportScripts.HANDLERS_FILE).append("\"></script>\n");
        }
        for (String folder : List.of("data/", "ui/")) {
            vfs.keySet().stream().filter(p -> p.startsWith(folder) && p.endsWith(".js"))
                    .forEach(p -> body.append("<script src=\"").append(p).append("\"></script>\n"));
        }

        Map<String, String> out = new LinkedHashMap<>();
        String html = CHART_JS_TAG.matcher(moved.html()).replaceAll("<script src=\"" + CHART_JS_FILE + "\"></script>");
        out.put(INDEX, assemble(html, head.toString(), body.toString()));
        out.putAll(moved.files());
        if (moved.handlers() != null) {
            out.put(ReportScripts.HANDLERS_FILE, moved.handlers());
        }
        vfs.forEach((path, content) -> {
            if (!path.equals(INDEX)) {
                out.put(path, content);
            }
        });
        out.forEach((path, content) -> {
            if (path.endsWith(".js")) {
                String found = ReportScripts.markupHandlerIn(path, content);
                if (found != null) {
                    leftOut.add(found);
                }
            }
        });
        // 위의 검사 뒤에 — 문서의 글은 실행되지 않는 문자열이고, HTML 파일이 제 틀 안에서 handler 째로 돌린다.
        out.put(DOCUMENT_FILE, documentScript(vfs, base.isBlank() ? MINIMAL_BASE : base));
        return out;
    }

    /**
     * 보고서가 {@code font-family} 로 부른 이름 가운데 제품이 싣는 것({@code shipped})과 싣지 않는 것({@code notShipped}). 보는 사람의
     * 기기에 있는 글꼴과 CSS 의 일반 이름은 어느 쪽도 아니다. 이름은 처음 적힌 모양 그대로, 적힌 순서다.
     */
    record FontNames(List<String> shipped, List<String> notShipped) {
    }

    static FontNames fontsNamed(Iterable<String> texts) {
        Map<String, String> called = new LinkedHashMap<>();
        for (String text : texts) {
            Matcher declaration = FONT_FAMILY_DECL.matcher(text);
            while (declaration.find()) {
                Matcher name = FONT_FAMILY_NAME.matcher(declaration.group(1));
                while (name.find()) {
                    String raw = name.group(1) != null ? name.group(1) : name.group(2) != null ? name.group(2) : name.group(3);
                    String shown = raw.replace("!important", "").strip();
                    if (!shown.isEmpty() && shown.indexOf('(') < 0) {
                        called.putIfAbsent(shown.toLowerCase(Locale.ROOT), shown);
                    }
                }
            }
        }
        Set<String> shipped = new LinkedHashSet<>();
        Set<String> notShipped = new LinkedHashSet<>();
        called.forEach((key, shown) -> {
            if (SHIPPED_FONTS.contains(key)) {
                shipped.add(shown);
            } else if (!SYSTEM_FONTS.contains(key)) {
                notShipped.add(shown);
            }
        });
        return new FontNames(List.copyOf(shipped), List.copyOf(notShipped));
    }

    // 보고서 화면이 다리를 심던 자리 — 머리는 <head …> 여는 태그 바로 뒤(없으면 </head> 앞, 그도 없으면 맨 앞), 본문은 </body> 앞(없으면
    // 맨 뒤). 함정: 속성 달린 <head lang> 를 놓치면 호환 층이 보고서의 머리 script 보다 뒤에 서서 그 dataset 읽기가 막힌다.
    private static String assemble(String base, String head, String body) {
        String lower = base.toLowerCase(Locale.ROOT);
        String result;
        Matcher open = HEAD_OPEN_TAG.matcher(base);
        if (open.find()) {
            result = base.substring(0, open.end()) + "\n" + head + base.substring(open.end());
        } else {
            int close = lower.indexOf("</head>");
            result = close >= 0 ? base.substring(0, close) + head + "\n" + base.substring(close) : head + base;
        }
        int end = result.toLowerCase(Locale.ROOT).indexOf("</body>");
        return end >= 0 ? result.substring(0, end) + body + "\n" + result.substring(end) : result + "\n" + body;
    }

    /**
     * 보고서 화면이 받던 문서 — {@code styles.css} 는 머리 맨 앞의 {@code <style>}, {@code data/*.js} 다음 {@code ui/*.js} 는 본문 끝의
     * {@code <script>} 로 합친다. 화면의 데이터 길은 넣지 않는다: 파일을 만드는 쪽이 제 데이터 길을 그 자리에 둔다.
     */
    private static String assembledDocument(Map<String, String> vfs, String base) {
        StringBuilder head = new StringBuilder();
        String styles = vfs.get(STYLES);
        if (styles != null && !styles.isBlank()) {
            head.append("<style data-rid=\"").append(STYLES).append("\">").append(styles).append("</style>\n");
        }
        StringBuilder body = new StringBuilder();
        for (String folder : List.of("data/", "ui/")) {
            vfs.forEach((path, content) -> {
                if (path.startsWith(folder) && path.endsWith(".js")) {
                    body.append("<script data-rid=\"").append(path.replace("\"", "&quot;")).append("\">")
                            .append(content).append("</script>\n");
                }
            });
        }
        return assemble(base, head.toString(), body.toString());
    }

    private static String documentScript(Map<String, String> vfs, String base) {
        try {
            return "// The report's document as the report screen received it, for the HTML download.\n"
                    + "window." + DOCUMENT_GLOBAL + " = "
                    + JsonMappers.DEFAULT.writeValueAsString(assembledDocument(vfs, base)) + ";\n";
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("the report's document could not be written for the HTML download", e);
        }
    }

    private static String datasetsScript(Long reportId, String title, Map<String, String> endpoints,
                                         List<Dataset> datasets, List<String> embedded) {
        ObjectNode value = JsonMappers.DEFAULT.createObjectNode();
        if (reportId != null) {
            value.put("reportId", reportId);
        }
        value.put("title", title);
        ObjectNode keys = value.putObject("datasets");
        endpoints.forEach(keys::put);
        ArrayNode ids = value.putArray("embedded");
        embedded.forEach(ids::add);
        ObjectNode labels = value.putObject("labels");
        for (Dataset dataset : datasets) {
            if (dataset.label() != null || dataset.columnMetadata() != null) {
                labels.putObject(dataset.key()).put("label", dataset.label()).put("columnMetadata", dataset.columnMetadata());
            }
        }
        return "// The title of the report this app was made from, which Data Endpoint answers each of its datasets,\n"
                + "// the Data Endpoints its document embeds, and what the report screen handed over beside each\n"
                + "// dataset's rows.\n"
                + "window." + DATASETS_GLOBAL + " = " + value + ";\n";
    }

    /** 문서의 데이터 스크립트가 품은 Data Endpoint 의 id — 품은 순서대로. 스크립트가 없거나 읽을 수 없으면 빈 목록이다. */
    static List<String> embeddedEndpointIds(String html) {
        if (html == null) {
            return List.of();
        }
        int at = -1;
        String prefix = null;
        for (String p : EMBEDDED_PREFIXES) {
            int i = html.indexOf(p);
            if (i >= 0 && (at < 0 || i < at)) {
                at = i;
                prefix = p;
            }
        }
        if (at < 0) {
            return List.of();
        }
        // 값 뒤에 함수가 이어지므로 JSON 값 하나만 읽고 멈춘다.
        try (JsonParser parser = JsonMappers.DEFAULT.getFactory().createParser(html.substring(at + prefix.length()))) {
            JsonNode node = JsonMappers.DEFAULT.readTree(parser);
            List<String> ids = new ArrayList<>();
            if (node != null && node.isObject()) {
                node.fieldNames().forEachRemaining(ids::add);
            }
            return List.copyOf(ids);
        } catch (IOException e) {
            return List.of();
        }
    }

    private static Map<String, String> parseFiles(String json) {
        try {
            return JsonMappers.DEFAULT.readValue(json, FILE_MAP);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(json);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
