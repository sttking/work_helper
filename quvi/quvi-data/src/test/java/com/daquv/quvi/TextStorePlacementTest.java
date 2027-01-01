package com.daquv.quvi;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — {@code quvi_text_store} 에는 한 컬럼을 넘거나 한없이 자라는 글만 산다. 코드가 읽고 쓰는 종류·칸은 모두
 * {@code text-store-placement.tsv} 에 자리와 함께 적혀 있고, 새 자리로 옮기거나 걷은 칸은 기동 보정만 읽고 쓴다. 목록의 형식은
 * tsv 머리에 있다.
 *
 * Rule: DL-I20
 */
class TextStorePlacementTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final String PLACEMENT = "/text-store-placement.tsv";
    private static final String MIGRATION_PACKAGE = Paths.get("com", "daquv", "quvi", "migration").toString();
    // 기동 보정 밖에서 읽고 써도 되는 것은 long 뿐이다.
    private static final String LONG = "long";
    private static final Set<String> ROWS = Set.of(LONG, "moved", "retired");

    // TextStoreService 의 public 메서드는 아래 셋 중 하나에 든다 — 어디에도 없는 메서드의 호출은 칸 없이 지나간다.
    // 칸 이름이 몇째 인자인가.
    private static final Map<String, Integer> FIELD_ARG = Map.ofEntries(
            Map.entry("write", 2), Map.entry("read", 2), Map.entry("readLocked", 2), Map.entry("readForUpdate", 2),
            Map.entry("exists", 2), Map.entry("existsLocked", 2), Map.entry("deleteByField", 2),
            Map.entry("deleteByFieldPrefix", 2), Map.entry("readByFieldPrefix", 2),
            Map.entry("readByFieldPrefixInIndexOrder", 2), Map.entry("readBatch", 2), Map.entry("existsBatch", 2),
            Map.entry("readAllByField", 1), Map.entry("writeBatch", 1), Map.entry("listEntityIdsWithField", 1),
            Map.entry("fieldNamesWithPrefix", 2), Map.entry("moveField", 2));

    // 칸 이름을 목록이나 앞뒤 조각으로 받는다 — 칸을 소스에서 못 읽으므로 ?ClassName 줄을 요구한다.
    private static final Set<String> MANY_FIELDS = Set.of(
            "writeBatchFields", "insertBatchFields", "insertBatchMultiField", "readBatchMultiField",
            "readBatchByFieldPrefixAndSuffix");

    // 종류나 entity 를 통째로 다뤄 칸을 받지 않는다.
    private static final Set<String> NO_FIELD = Set.of(
            "deleteByEntity", "deleteFieldsSlice", "deleteByEntityIdPrefix", "deleteByEntityIds", "moveEntity",
            "copyEntity", "listEntityIdsByPrefix");

    private static final Pattern CALL = Pattern.compile("\\b(?:textStoreService|textStore)\\s*\\.\\s*(\\w+)\\s*\\(");
    private static final Pattern STRING_CONST = Pattern.compile(
            "static\\s+final\\s+String\\s+(\\w+)\\s*=\\s*\"([^\"]*)\"\\s*;");
    private static final Pattern KIND_CONST = Pattern.compile(
            "static\\s+final\\s+TextStoreEntityType\\s+(\\w+)\\s*=\\s*(?:TextStoreEntityType\\.)?([A-Z][A-Z0-9_]*)\\s*;");
    private static final Pattern STATIC_IMPORT = Pattern.compile("import\\s+static\\s+[\\w.]+\\.(\\w+)\\.(\\w+)\\s*;");
    private static final Pattern KIND_ARG = Pattern.compile("(?:TextStoreEntityType\\.)?([A-Z][A-Z0-9_]*)");
    private static final Pattern LITERAL = Pattern.compile("\"([^\"\\\\]*)\"");
    private static final Pattern QUALIFIED_CONST = Pattern.compile("(\\w+)\\.([A-Z][A-Z0-9_]*)");
    private static final Pattern PREFIX_CONCAT = Pattern.compile("(\"[^\"\\\\]*\"|\\w+(?:\\.\\w+)?)\\s*\\+.*", Pattern.DOTALL);

    private static Map<TextStoreEntityType, Map<String, String>> placement;
    private static List<Use> uses;

    /** {@code field} — 칸 이름, {@code prefix*}(앞부분만 정해진 이름), null(소스에서 못 읽음), "-"(칸을 받지 않는 호출). */
    record Use(String file, String cls, boolean migration, String method, TextStoreEntityType kind, String field) {
    }

    @BeforeAll
    static void scan() throws IOException {
        placement = readPlacement();
        uses = scanSources();
    }

    @Test
    void everyKindIsListed() {
        Set<TextStoreEntityType> missing = Arrays.stream(TextStoreEntityType.values())
                .filter(k -> !placement.containsKey(k))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(missing)
                .as("text-store-placement.tsv 에 없는 종류 — 칸마다 자리를 정해 적는다(한 컬럼을 넘거나 한없이 자라는 글이 아니면 "
                        + "text_store 에 두지 않는다)")
                .isEmpty();
    }

    @Test
    void everyFieldInCodeIsListed() {
        Set<String> unlisted = new TreeSet<>();
        for (Use use : uses) {
            Map<String, String> fields = placement.getOrDefault(use.kind(), Map.of());
            if ("-".equals(use.field())) {
                continue;
            }
            if (use.field() == null) {
                if (!use.migration() && !fields.containsKey("?" + use.cls())) {
                    unlisted.add(use.file() + " → " + use.kind() + " (칸 이름을 식으로 만든다 — 만드는 이름들을 적고 ?"
                            + use.cls() + " 줄을 더한다)");
                }
            } else if (match(fields, use.field()) == null) {
                unlisted.add(use.file() + " → " + use.kind() + "." + use.field());
            }
        }
        assertThat(unlisted)
                .as("text-store-placement.tsv 에 없는 칸 — 한 컬럼을 넘거나 한없이 자라는 글이면 long 으로 크기 근거와 함께 "
                        + "더하고, 아니면 주인 행의 컬럼이나 자기 표에 둔다")
                .isEmpty();
    }

    @Test
    void movedFieldsAreReadOnlyByStartupCorrections() {
        Set<String> outside = new TreeSet<>();
        for (Use use : uses) {
            // 지우기는 주인이 사라질 때 옛 칸도 함께 걷는 것이라 막지 않는다.
            if (use.migration() || use.field() == null || "-".equals(use.field()) || use.method().startsWith("delete")) {
                continue;
            }
            Map<String, String> fields = placement.getOrDefault(use.kind(), Map.of());
            String key = match(fields, use.field());
            if (key != null && !LONG.equals(fields.get(key))) {
                outside.add(use.file() + " → " + use.kind() + "." + use.field() + " (" + use.method() + ")");
            }
        }
        assertThat(outside)
                .as("새 자리로 옮기거나 걷은 칸을 기동 보정 밖에서 읽거나 쓴다 — 새 자리를 읽는다")
                .isEmpty();
    }

    @Test
    void everyDynamicNameDeclarationHasItsClass() {
        Set<String> classes = uses.stream().filter(u -> u.field() == null).map(Use::cls).collect(Collectors.toSet());
        Set<String> stale = new TreeSet<>();
        placement.forEach((kind, fields) -> fields.keySet().stream()
                .filter(f -> f.startsWith("?") && !classes.contains(f.substring(1)))
                .forEach(f -> stale.add(kind + " " + f)));
        assertThat(stale)
                .as("칸 이름을 식으로 만드는 class 가 더 없다 — 목록의 ? 줄을 지운다")
                .isEmpty();
    }

    @Test
    void everyTextStoreMethodIsClassified() {
        Set<String> declared = new TreeSet<>();
        Set<String> wrong = new TreeSet<>();
        for (Method m : TextStoreService.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(m.getModifiers()) || m.isSynthetic()) {
                continue;
            }
            String name = m.getName();
            declared.add(name);
            Integer index = FIELD_ARG.get(name);
            if (index != null) {
                if (m.getParameterCount() <= index || m.getParameterTypes()[index] != String.class) {
                    wrong.add(name + " — " + index + "째 인자가 칸 이름(String)이 아니다");
                }
            } else if (!MANY_FIELDS.contains(name) && !NO_FIELD.contains(name)) {
                wrong.add(name + " — FIELD_ARG·MANY_FIELDS·NO_FIELD 어디에도 없다");
            }
        }
        Stream.of(FIELD_ARG.keySet(), MANY_FIELDS, NO_FIELD).flatMap(Set::stream)
                .filter(name -> !declared.contains(name))
                .forEach(name -> wrong.add(name + " — TextStoreService 에 더 없다"));
        assertThat(wrong)
                .as("TextStoreService 의 public 메서드가 칸을 몇째 인자로 받는지 이 테스트가 알아야 스캔이 그 호출의 칸을 본다")
                .isEmpty();
    }

    // ---- 목록 ----

    private static Map<TextStoreEntityType, Map<String, String>> readPlacement() throws IOException {
        Map<TextStoreEntityType, Map<String, String>> out = new LinkedHashMap<>();
        try (InputStream in = TextStorePlacementTest.class.getResourceAsStream(PLACEMENT)) {
            assertThat(in).as(PLACEMENT).isNotNull();
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            for (String line : text.split("\n")) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                // 끝이 빈 note 도 칸으로 남겨, 빈 note 가 칸 수가 아니라 아래 note 검사에 걸리게 한다.
                String[] cols = line.split("\t", -1);
                assertThat(cols.length).as("kind<TAB>field<TAB>row<TAB>note: " + line).isGreaterThanOrEqualTo(4);
                assertThat(cols[2]).as("long·moved·retired 만 적는다: " + line).isIn(ROWS);
                assertThat(cols[3]).as("왜 그 자리인지 적는다: " + line).isNotBlank();
                out.computeIfAbsent(TextStoreEntityType.valueOf(cols[0]), k -> new LinkedHashMap<>()).put(cols[1], cols[2]);
            }
        }
        return out;
    }

    /** 칸 이름과 맞는 목록의 키 — 목록의 {@code prefix*} 는 앞이 같은 칸 모두와 맞는다. */
    private static String match(Map<String, String> fields, String field) {
        if (fields.containsKey(field)) {
            return field;
        }
        String head = field.endsWith("*") ? field.substring(0, field.length() - 1) : field;
        return fields.keySet().stream()
                .filter(f -> f.endsWith("*") && head.startsWith(f.substring(0, f.length() - 1)))
                .max((a, b) -> Integer.compare(a.length(), b.length()))
                .orElse(null);
    }

    // ---- 소스 ----

    private static List<Use> scanSources() throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(MAIN_JAVA)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                sources.put(MAIN_JAVA.relativize(file).toString(), Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        Map<String, String> globalConsts = new HashMap<>();
        sources.forEach((path, source) -> {
            Matcher m = STRING_CONST.matcher(source);
            while (m.find()) {
                globalConsts.put(className(path) + "." + m.group(1), m.group(2));
            }
        });

        List<Use> out = new ArrayList<>();
        Set<String> kindNames = Arrays.stream(TextStoreEntityType.values()).map(Enum::name).collect(Collectors.toSet());
        sources.forEach((path, source) -> {
            if (path.endsWith("TextStoreService.java") && !path.contains("Chat")) {
                return;
            }
            String cls = className(path);
            boolean migration = path.contains(MIGRATION_PACKAGE);
            Map<String, String> localConsts = new HashMap<>();
            Matcher si = STATIC_IMPORT.matcher(source);
            while (si.find()) {
                String value = globalConsts.get(si.group(1) + "." + si.group(2));
                if (value != null) {
                    localConsts.put(si.group(2), value);
                }
            }
            Matcher sc = STRING_CONST.matcher(source);
            while (sc.find()) {
                localConsts.put(sc.group(1), sc.group(2));
            }
            Map<String, String> localKinds = new HashMap<>();
            Matcher kc = KIND_CONST.matcher(source);
            while (kc.find()) {
                localKinds.put(kc.group(1), kc.group(2));
            }
            Matcher call = CALL.matcher(source);
            while (call.find()) {
                List<String> args = arguments(source, call.end());
                if (args.isEmpty()) {
                    continue;
                }
                String kindName = localKinds.get(args.get(0));
                if (kindName == null) {
                    Matcher km = KIND_ARG.matcher(args.get(0));
                    kindName = km.matches() && kindNames.contains(km.group(1)) ? km.group(1) : null;
                }
                // 종류를 변수로 받는 범용 자리(기동 보정·version 복사)는 부르는 쪽에서 종류가 보이므로 여기서 보지 않는다.
                if (kindName == null) {
                    continue;
                }
                TextStoreEntityType kind = TextStoreEntityType.valueOf(kindName);
                String method = call.group(1);
                Integer index = FIELD_ARG.get(method);
                String field;
                if (index != null) {
                    field = args.size() > index ? resolve(args.get(index), localConsts, globalConsts) : null;
                } else {
                    field = MANY_FIELDS.contains(method) ? null : "-";
                }
                out.add(new Use(path, cls, migration, method, kind, field));
            }
        });
        return out;
    }

    private static String className(String path) {
        return Paths.get(path).getFileName().toString().replace(".java", "");
    }

    /** 칸 이름 — 글자 그대로, 상수, 또는 "앞부분 + 식" 이면 {@code 앞부분*}. 못 읽으면 null. */
    private static String resolve(String raw, Map<String, String> local, Map<String, String> global) {
        String exact = constant(raw, local, global);
        if (exact != null) {
            return exact;
        }
        Matcher concat = PREFIX_CONCAT.matcher(raw);
        if (concat.matches()) {
            String prefix = constant(concat.group(1), local, global);
            if (prefix != null && !prefix.isEmpty()) {
                return prefix + "*";
            }
        }
        return null;
    }

    private static String constant(String raw, Map<String, String> local, Map<String, String> global) {
        Matcher lit = LITERAL.matcher(raw);
        if (lit.matches()) {
            return lit.group(1);
        }
        if (local.containsKey(raw)) {
            return local.get(raw);
        }
        Matcher q = QUALIFIED_CONST.matcher(raw);
        if (q.matches()) {
            return global.get(q.group(1) + "." + q.group(2));
        }
        return null;
    }

    /** {@code (} 바로 뒤에서 시작해 짝이 맞는 {@code )} 까지의 최상위 인자들. */
    private static List<String> arguments(String source, int start) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        boolean inString = false;
        for (int i = start; i < source.length(); i++) {
            char c = source.charAt(i);
            if (inString) {
                current.append(c);
                if (c == '\\' && i + 1 < source.length()) {
                    current.append(source.charAt(++i));
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    inString = true;
                    current.append(c);
                }
                case '(', '[', '{' -> {
                    depth++;
                    current.append(c);
                }
                case ')', ']', '}' -> {
                    if (depth == 0 && c == ')') {
                        args.add(current.toString().strip());
                        return args;
                    }
                    depth--;
                    current.append(c);
                }
                case ',' -> {
                    if (depth == 0) {
                        args.add(current.toString().strip());
                        current.setLength(0);
                    } else {
                        current.append(c);
                    }
                }
                default -> current.append(c);
            }
        }
        return args;
    }
}
