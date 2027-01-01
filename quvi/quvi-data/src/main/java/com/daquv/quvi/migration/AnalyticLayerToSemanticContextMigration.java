package com.daquv.quvi.migration;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.SetupException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import lombok.extern.slf4j.Slf4j;

/**
 * Analysis Context 하나를 같은 version 의 Universe 소유 Skill 하나로 옮긴다 — 켜진 채, NL2SQL 의 SQL_AGENT 에 실리게.
 * 이름은 Analysis Context 이름, 적용 조건은 그 설명, 본문은 묶는 기준·재는 값·쪼개 보는 축을 인용({@code [[...]]})으로
 * 적은 산문이다. 저장된 id 는 그 version 의 지금 이름으로 풀고, 풀리지 않는 참조는 글자로 남기고 {@code (삭제됨)} 을 붙인다.
 *
 * <p>계약 — 재실행해도 결과가 같다: 이 이관이 그 version 에 만든 같은 이름의 행이 있으면 그 Analysis Context 는 건너뛴다.
 *
 * <p>⚠️ Semantic Layer·custom context 엔티티에 기대지 말 것 — 이 클래스는 Analytic Layer 표가 걷힌 뒤에도 fresh 설치에서
 * 돈다(그때는 옮길 행이 없다). ⚠️ 배포되면 FQCN 이 고정된다 — 개명할 수 없다.
 */
@Slf4j
public class AnalyticLayerToSemanticContextMigration implements CustomTaskChange {

    static final String CREATED_BY = "migration:analytic-layer";
    static final String TITLE_SUFFIX = " (Analytic Layer)";
    static final int MAX_WHEN = 500;
    static final int MAX_TITLE = 200;

    // CustomContextScopes·ContextScopeService 가 읽는 자리 그대로다 — 키는 항목 이름, 값은 이름 목록.
    private static final String SCOPE_STORE = "CONTEXT_SCOPE_VERSION";
    private static final String LEGACY_SCOPE_STORE = "CONTEXT_SCOPE";
    private static final String TYPES_FIELD = "customContexts";
    private static final String NODES_FIELD = "customContextNodes";
    private static final String BODY_STORE = "AGENT_CUSTOM_CONTEXT";
    private static final String BODY_FIELD = "body";
    private static final int TEXT_CHUNK_BYTES = 4000;
    private static final TypeReference<Map<String, List<String>>> SCOPE_SHAPE = new TypeReference<>() {};

    private int converted;
    private int skipped;

    record Ref(String kind, Long targetId) {}

    record Axis(Long refId, String strategy, boolean timeAxis) {}

    record Source(Long contextId, Long versionId, String name, String description,
                  Long anchorRefId, List<Long> measureRefIds, List<Axis> axes) {}

    /** 한 version 의 이름표 — 저장된 id 를 그 version 의 지금 이름으로 푼다. */
    record Names(Map<Long, Ref> refs, Map<Long, String> elements, Map<Long, String> expressions) {

        String cite(Long analyticRefId) {
            Ref ref = refs.get(analyticRefId);
            if (ref == null) {
                return "참조 #" + analyticRefId + " (삭제됨)";
            }
            boolean element = "ELEMENT".equals(ref.kind());
            String name = element ? elements.get(ref.targetId()) : expressions.get(ref.targetId());
            if (name == null) {
                return (element ? "Semantic Column #" : "Expression #") + ref.targetId() + " (삭제됨)";
            }
            return "[[" + name + "]]";
        }
    }

    record Skill(String when, String body) {}

    @Override
    public void execute(Database database) throws CustomChangeException {
        JdbcConnection conn = (JdbcConnection) database.getConnection();
        try {
            Map<Long, List<Source>> byVersion = sources(conn);
            for (Map.Entry<Long, List<Source>> entry : byVersion.entrySet()) {
                convertVersion(conn, entry.getKey(), entry.getValue());
            }
            log.info("[AnalyticLayerToSemanticContext] 완료 — Skill {}건 생성, 이미 옮긴 {}건 건너뜀", converted, skipped);
        } catch (Exception e) {
            throw new CustomChangeException("Failed to convert Analysis Contexts into Semantic Context Skills", e);
        }
    }

    private void convertVersion(JdbcConnection conn, Long versionId, List<Source> contexts) throws Exception {
        Long universeId = universeOf(conn, versionId);
        if (universeId == null) {
            log.warn("[AnalyticLayerToSemanticContext] version 행이 없어 옮기지 않는다 — versionId={} 건수={}",
                    versionId, contexts.size());
            return;
        }
        Names names = names(conn, versionId);
        Map<String, String> existing = universeTitles(conn, versionId);
        Set<String> taken = new HashSet<>();
        existing.keySet().forEach(t -> taken.add(t.toLowerCase(Locale.ROOT)));

        Map<String, Set<String>> types = scope(conn, versionId, universeId, TYPES_FIELD);
        Map<String, Set<String>> nodes = scope(conn, versionId, universeId, NODES_FIELD);
        boolean wired = false;
        Timestamp now = new Timestamp(System.currentTimeMillis());

        for (Source source : contexts) {
            String base = baseTitle(source);
            if (alreadyConverted(existing, base)) {
                skipped++;
                continue;
            }
            String title = uniqueTitle(base, taken);
            taken.add(title.toLowerCase(Locale.ROOT));
            Skill skill = compose(source, names);
            long id = insertSkill(conn, versionId, title, skill.when(), now);
            writeText(conn, BODY_STORE, String.valueOf(id), BODY_FIELD, skill.body());
            // 이름이 키다 — 지운 항목이 남긴 같은 이름의 옛 배선이 있으면 그 값으로 읽히므로 덮어 쓴다.
            put(types, title, Set.of("NL2SQL"));
            put(nodes, title, Set.of("SQL_AGENT"));
            wired = true;
            converted++;
        }
        if (wired) {
            writeText(conn, SCOPE_STORE, String.valueOf(versionId), TYPES_FIELD, json(types));
            writeText(conn, SCOPE_STORE, String.valueOf(versionId), NODES_FIELD, json(nodes));
        }
    }

    // ===== 본문 =====

    /** 적용 조건과 본문 — 같은 입력은 언제나 같은 글이다. */
    static Skill compose(Source source, Names names) {
        String description = source.description() == null ? "" : source.description().strip();
        String when;
        boolean whenCut;
        if (description.isEmpty()) {
            when = truncate(source.name() + " — 이 주제를 분석할 때", MAX_WHEN);
            whenCut = false;
        } else if (description.length() <= MAX_WHEN) {
            when = description;
            whenCut = false;
        } else {
            when = truncate(firstSentence(description), MAX_WHEN);
            whenCut = true;
        }

        StringBuilder body = new StringBuilder();
        if (whenCut) {
            body.append(description).append("\n\n");
        }
        if (source.anchorRefId() != null) {
            body.append("## 묶는 기준\n- ").append(names.cite(source.anchorRefId())).append("\n\n");
        }
        if (!source.measureRefIds().isEmpty()) {
            body.append("## 재는 값\n");
            for (Long refId : source.measureRefIds()) {
                body.append("- ").append(names.cite(refId)).append('\n');
            }
            body.append('\n');
        }
        if (!source.axes().isEmpty()) {
            body.append("## 쪼개 보는 축 (우선순위 순)\n");
            int n = 1;
            for (Axis axis : source.axes()) {
                body.append(n++).append(". ").append(names.cite(axis.refId()));
                if (axis.timeAxis()) {
                    body.append(" (시간 축)");
                }
                body.append('\n');
                if (axis.strategy() != null && !axis.strategy().isBlank()) {
                    body.append("   전략: ").append(axis.strategy().strip().replace("\n", "\n   ")).append('\n');
                }
            }
        }
        String text = body.toString().strip();
        return new Skill(when, text.isEmpty() ? source.name() : text);
    }

    // 소수점(3.5%)은 문장 끝이 아니다 — 끝 표지 뒤가 공백이거나 글의 끝이어야 끝이다. 줄바꿈도 끝이다.
    static String firstSentence(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                return text.substring(0, i).strip();
            }
            if (c == '.' || c == '?' || c == '!' || c == '。') {
                if (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1))) {
                    return text.substring(0, i + 1).strip();
                }
            }
        }
        return text;
    }

    // ===== 이름 =====

    // AgentCustomContextService 의 정규화와 같다 — 카탈로그 한 줄·프롬프트 치환 토큰을 깨는 글자를 지운다.
    static String baseTitle(Source source) {
        String raw = source.name() == null ? "" : source.name();
        String normalized = raw.replaceAll("[\\p{Cntrl}\"'<>{}\\\\]", " ").replaceAll("\\s+", " ").trim();
        return normalized.isEmpty() ? "Analysis Context " + source.contextId() : normalized;
    }

    /**
     * 같은 version 의 Universe 항목이나 제품 skill 과 겹치면 꼬리표를 붙인다. 배선이 이름을 대소문자 없이 키로 쓰므로
     * 겹침도 대소문자 없이 본다.
     */
    static String uniqueTitle(String base, Set<String> takenLower) {
        if (isFree(base, takenLower)) {
            return truncate(base, MAX_TITLE);
        }
        for (int n = 1; ; n++) {
            String suffix = n == 1 ? TITLE_SUFFIX : TITLE_SUFFIX.substring(0, TITLE_SUFFIX.length() - 1) + " " + n + ")";
            String candidate = truncate(base, MAX_TITLE - suffix.length()).strip() + suffix;
            if (isFree(candidate, takenLower)) {
                return candidate;
            }
        }
    }

    private static boolean isFree(String title, Set<String> takenLower) {
        return !takenLower.contains(title.toLowerCase(Locale.ROOT)) && !ProductSkills.owns(title);
    }

    private static boolean alreadyConverted(Map<String, String> existing, String base) {
        for (Map.Entry<String, String> e : existing.entrySet()) {
            if (CREATED_BY.equals(e.getValue()) && derivedFrom(e.getKey(), base)) {
                return true;
            }
        }
        return false;
    }

    /** {@link #uniqueTitle} 가 {@code base} 에서 지을 수 있는 이름인가. */
    static boolean derivedFrom(String title, String base) {
        if (title.equals(truncate(base, MAX_TITLE))) {
            return true;
        }
        int at = title.lastIndexOf(TITLE_SUFFIX.substring(0, TITLE_SUFFIX.length() - 1));
        if (at < 0) {
            return false;
        }
        String suffix = title.substring(at);
        return suffix.matches(" \\(Analytic Layer( \\d+)?\\)")
                && title.substring(0, at).equals(truncate(base, MAX_TITLE - suffix.length()).strip());
    }

    // ===== 읽기 =====

    private static Map<Long, List<Source>> sources(JdbcConnection conn) throws Exception {
        Map<Long, Map<Long, String[]>> contexts = new TreeMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT context_id, version_id, name, description FROM quvi_analysis_context"
                        + " ORDER BY version_id, context_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                contexts.computeIfAbsent(rs.getLong(2), v -> new LinkedHashMap<>())
                        .put(rs.getLong(1), new String[]{rs.getString(3), rs.getString(4)});
            }
        }
        Map<String, Long> anchors = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT version_id, context_id, ref_id FROM quvi_analysis_context_anchor"
                        + " ORDER BY version_id, context_id, context_anchor_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                anchors.putIfAbsent(rs.getLong(1) + ":" + rs.getLong(2), rs.getLong(3));
            }
        }
        Map<String, List<Long>> measures = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT version_id, context_id, ref_id FROM quvi_analysis_context_measure"
                        + " ORDER BY version_id, context_id, sort_order, context_measure_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                measures.computeIfAbsent(rs.getLong(1) + ":" + rs.getLong(2), k -> new ArrayList<>()).add(rs.getLong(3));
            }
        }
        Map<String, List<Axis>> axes = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT version_id, context_id, ref_id, strategy, time_axis FROM quvi_analysis_axis"
                        + " ORDER BY version_id, context_id, priority, axis_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                axes.computeIfAbsent(rs.getLong(1) + ":" + rs.getLong(2), k -> new ArrayList<>())
                        .add(new Axis(rs.getLong(3), rs.getString(4), "Y".equalsIgnoreCase(rs.getString(5))));
            }
        }

        Map<Long, List<Source>> out = new LinkedHashMap<>();
        contexts.forEach((versionId, byId) -> byId.forEach((contextId, row) -> {
            String key = versionId + ":" + contextId;
            out.computeIfAbsent(versionId, v -> new ArrayList<>()).add(new Source(contextId, versionId, row[0], row[1],
                    anchors.get(key), measures.getOrDefault(key, List.of()), axes.getOrDefault(key, List.of())));
        }));
        return out;
    }

    private static Long universeOf(JdbcConnection conn, Long versionId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT universe_id FROM quvi_layer_version WHERE version_id = ?")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        }
    }

    /** 인용에 쓰는 이름은 화면과 같다 — semantic table 은 이름(없으면 테이블), 컬럼은 이름(없으면 물리 컬럼). */
    private static Names names(JdbcConnection conn, Long versionId) throws Exception {
        Map<Long, Ref> refs = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT analytic_ref_id, ref_kind, ref_id FROM quvi_analytic_ref WHERE version_id = ?")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    refs.put(rs.getLong(1), new Ref(rs.getString(2), rs.getLong(3)));
                }
            }
        }
        Map<Long, String> models = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT model_id, name, table_name FROM quvi_semantic_model WHERE version_id = ?")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    models.put(rs.getLong(1), firstPresent(rs.getString(2), rs.getString(3)));
                }
            }
        }
        Map<Long, String> elements = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT element_id, model_id, name, column_name FROM quvi_semantic_element WHERE version_id = ?")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String model = models.get(rs.getLong(2));
                    String element = firstPresent(rs.getString(3), rs.getString(4));
                    if (model != null && element != null) {
                        elements.put(rs.getLong(1), model + "." + element);
                    }
                }
            }
        }
        Map<Long, String> expressions = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT expression_id, name FROM quvi_semantic_expression WHERE version_id = ?")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getString(2) != null && !rs.getString(2).isBlank()) {
                        expressions.put(rs.getLong(1), rs.getString(2));
                    }
                }
            }
        }
        return new Names(refs, elements, expressions);
    }

    /** title → created_by. */
    private static Map<String, String> universeTitles(JdbcConnection conn, Long versionId) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT title, created_by FROM quvi_agent_custom_context WHERE version_id = ? AND owner_type = 'UNIVERSE'")) {
            ps.setLong(1, versionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        return out;
    }

    // 그 version 에 이 종류가 아직 적힌 적이 없으면 옛 Universe 단위 값에서 시작한다 — 기동의 옛 값 펼치기는 이미 적힌
    // 종류를 건너뛰므로, 빈 값에서 시작하면 그 version 이 옛 값을 영영 못 받는다.
    private static Map<String, Set<String>> scope(JdbcConnection conn, Long versionId, Long universeId, String field)
            throws Exception {
        String json = readText(conn, SCOPE_STORE, String.valueOf(versionId), field);
        if (json == null) {
            json = readText(conn, LEGACY_SCOPE_STORE, String.valueOf(universeId), field);
        }
        Map<String, Set<String>> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (json == null || json.isBlank()) {
            return out;
        }
        Map<String, List<String>> raw = JsonMappers.DEFAULT.readValue(json, SCOPE_SHAPE);
        raw.forEach((name, values) -> out.put(name, values == null ? new TreeSet<>() : new TreeSet<>(values)));
        return out;
    }

    private static void put(Map<String, Set<String>> scope, String title, Set<String> values) {
        scope.remove(title);
        scope.put(title, new TreeSet<>(values));
    }

    private static String json(Map<String, Set<String>> scope) throws Exception {
        Map<String, List<String>> raw = new LinkedHashMap<>();
        scope.forEach((name, values) -> raw.put(name, values.stream().sorted().toList()));
        return JsonMappers.DEFAULT.writeValueAsString(raw);
    }

    // ===== 쓰기 =====

    // id 는 컬럼 DEFAULT(시퀀스)에 맡긴다 — NEXTVAL 문법이 dialect 마다 갈린다. (version, owner_key, title) 이 유일해 되읽는다.
    private static long insertSkill(JdbcConnection conn, Long versionId, String title, String when, Timestamp now)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_agent_custom_context (version_id, owner_type, owner_key, kind, title, description,"
                        + " priority, status, created_by, created_at, updated_at)"
                        + " VALUES (?, 'UNIVERSE', '*', 'SKILL', ?, ?, 0, 'ACTIVE', ?, ?, ?)")) {
            ps.setLong(1, versionId);
            ps.setString(2, title);
            ps.setString(3, when);
            ps.setString(4, CREATED_BY);
            ps.setTimestamp(5, now);
            ps.setTimestamp(6, now);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM quvi_agent_custom_context WHERE version_id = ? AND owner_key = '*' AND title = ?")) {
            ps.setLong(1, versionId);
            ps.setString(2, title);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("방금 넣은 Skill 을 되읽지 못했다: versionId=" + versionId + " " + title);
                }
                return rs.getLong(1);
            }
        }
    }

    private static String readText(JdbcConnection conn, String type, String id, String field) throws Exception {
        StringBuilder out = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT content FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?"
                        + " ORDER BY seq")) {
            ps.setString(1, type);
            ps.setString(2, id);
            ps.setString(3, field);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (out == null) out = new StringBuilder();
                    String chunk = rs.getString(1);
                    if (chunk != null) out.append(chunk);
                }
            }
        }
        return out == null ? null : out.toString();
    }

    // TextStoreService 와 같은 자르기 — 코드포인트를 쪼개지 않고 4000 byte 안에서 자른다.
    private static void writeText(JdbcConnection conn, String type, String id, String field, String text)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM quvi_text_store WHERE entity_type = ? AND entity_id = ? AND field_name = ?")) {
            ps.setString(1, type);
            ps.setString(2, id);
            ps.setString(3, field);
            ps.executeUpdate();
        }
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int bytes = 0;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            String ch = new String(Character.toChars(codePoint));
            int size = ch.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > TEXT_CHUNK_BYTES) {
                chunks.add(current.toString());
                current.setLength(0);
                bytes = 0;
            }
            current.append(ch);
            bytes += size;
            offset += Character.charCount(codePoint);
        }
        if (current.length() > 0) {
            chunks.add(current.toString());
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) VALUES (?, ?, ?, ?, ?)")) {
            for (int seq = 0; seq < chunks.size(); seq++) {
                ps.setString(1, type);
                ps.setString(2, id);
                ps.setString(3, field);
                ps.setInt(4, seq);
                ps.setString(5, chunks.get(seq));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static String firstPresent(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return null;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    @Override
    public String getConfirmationMessage() {
        return "Analysis Contexts converted into Semantic Context Skills — created=" + converted + ", skipped=" + skipped;
    }

    @Override
    public void setUp() throws SetupException {
    }

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {
    }

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
