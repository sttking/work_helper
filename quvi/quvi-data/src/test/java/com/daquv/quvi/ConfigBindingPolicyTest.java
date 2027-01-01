package com.daquv.quvi;

import com.daquv.quvi.config.ConfigSurface;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 설정 경계의 정량 보증 두 가지.
 *
 * <p>① 설정 표면({@link ConfigSurface})과 {@code application.yml} 이 갈리는 수 = 0. 정본 목록을
 * 만들면 그 목록 자체가 어긋날 수 있는 또 하나의 사본이 되는데, 둘을 한 테스트로
 * 묶어 그 재발을 막는다. 양방향이다 — yml 에서 L1/L2 로 적힌 키가 표면에 없으면 그 키는 이름이
 * 어긋나도 기동 로그에 한 줄도 남지 않는다.
 *
 * <p>② 코드 기본값({@code ${…}} 문자열·{@code @DefaultValue})과 yml 리터럴의 불일치 = 0. yml 에 상수로 박힌 키는 기본값이 두
 * 벌(코드·yml)이고 yml 이 항상 이긴다. 어긋나면 코드를 읽는 사람이 틀린 값을 읽고, yml 줄이
 * 지워지는 순간 동작이 조용히 바뀐다.
 *
 * <p>③ 코드 기본값과 yml placeholder 기본값의 불일치 = 0. ②와 근거가 같다 — 다만
 * 이쪽은 env 통로가 있어 배포가 값을 줄 수도 있고, 그래서 죽은 값인 채로 더 오래 산다.
 *
 * <p>④ yml placeholder 기본값이 Daquv 가 운영하는 호스트를 가리키는 수 = 0. 값을 빠뜨린 고객 배포가 조용히 우리 dev DB 로
 * 자격 증명을 보내거나 dev 도메인을 신뢰된 출처로 받는다.
 *
 * <p>컨텍스트를 띄우지 않는다 — 설정 조합·profile 게이트와 무관하게 전수를 봐야 하므로
 * ({@code HttpMethodPolicyTest} 와 같은 이유).
 */
class ConfigBindingPolicyTest {

    private static final Path YML = Paths.get("src/main/resources/application.yml");
    private static final Path JAVA_ROOT = Paths.get("src/main/java");

    /**
     * yml 에서 L1/L2 로 적혔지만 설정 표면에 두지 않는 키 — 해석값이 기동 로그에 그대로 찍히므로 비밀에서 나온 값은 뺀다.
     * 이 키만 빠진 배포는 그 기능이 경고를 남기고 꺼진다.
     */
    private static final Set<String> SURFACE_SECRET_EXEMPT =
            Set.of("quvi.oauth.front-resource.client-secret-hash");

    @Test
    void configSurfaceKeysAreDeclaredInYmlWithMatchingDefaults() throws IOException {
        Map<String, String> yml = flattenYaml(YML);
        List<String> violations = new ArrayList<>();

        for (ConfigSurface.Key key : ConfigSurface.all()) {
            String declared = yml.get(key.name());
            if (declared == null) {
                violations.add(key.name() + " — application.yml 에 선언 없음");
                continue;
            }
            if (!declared.startsWith("${")) {
                violations.add(key.name() + " — env 통로 없이 리터럴로 박혀 있음: " + declared);
                continue;
            }
            String ymlDefault = placeholderDefault(declared);
            if (!key.defaultValue().equals(ymlDefault)) {
                violations.add(key.name() + " — 기본값 불일치: ConfigSurface=" + key.defaultValue()
                        + " / yml=" + ymlDefault);
            }
        }

        assertThat(violations)
                .as("설정 표면은 application.yml 에 ${ENV:기본값} 으로 선언돼 있어야 한다 "
                        + "— ConfigSurface·yml 을 함께 고칠 것:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }

    @Test
    void ymlTieredKeysAreOnConfigSurface() throws IOException {
        List<String> surface = ConfigSurface.all().stream().map(ConfigSurface.Key::name).toList();
        List<String> violations = new ArrayList<>();

        for (String key : tieredYmlKeys(YML)) {
            if (!surface.contains(key) && !SURFACE_SECRET_EXEMPT.contains(key)) {
                violations.add(key);
            }
        }

        assertThat(violations)
                .as("application.yml 에서 L1/L2 로 적힌 키는 설정 표면에 있어야 기동 로그에 해석값이 남는다 "
                        + "— ConfigSurface 에 올리거나(비우면 꺼지는 키는 Key.gate 로 그 뜻까지) yml 의 tier 를 고칠 것:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }

    @Test
    void valueDefaultsMatchYmlLiterals() throws IOException {
        Map<String, String> yml = flattenYaml(YML);
        List<String> violations = new ArrayList<>();

        for (ValueSite site : scanValueAnnotations(JAVA_ROOT).sites()) {
            // SpEL 기본값(#{null})은 비교할 리터럴이 아니다.
            if (site.defaultValue() == null || site.defaultValue().contains("#{")) {
                continue;
            }
            String literal = yml.get(site.key());
            // yml 에 없거나(코드 기본값이 유일한 정본), 빈 값이거나, env 통로면 두 벌 문제가 없다.
            if (literal == null || literal.isEmpty() || literal.contains("${")) {
                continue;
            }
            if (!unquote(site.defaultValue()).equals(literal)) {
                violations.add(site.file() + " — " + site.key()
                        + ": 코드 기본값=" + site.defaultValue() + " / yml=" + literal);
            }
        }

        assertThat(violations)
                .as("yml 리터럴이 항상 이기므로 코드 기본값은 죽은 값이다 — 두 벌이 갈리면 "
                        + "코드를 읽는 사람이 틀린 값을 읽는다:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }

    /**
     * env 통로 쪽 짝 — yml placeholder 의 기본값과 코드 기본값이 갈리면 코드 쪽은
     * 닿지 않는 죽은 값이 된다. ②와 근거가 같고(yml 이 항상 이긴다), 추가로 yml 줄이 지워지는
     * 순간 동작이 그 죽은 값으로 조용히 바뀐다.
     */
    @Test
    void valueDefaultsMatchYmlPlaceholderDefaults() throws IOException {
        Map<String, String> yml = flattenYaml(YML);
        List<String> violations = new ArrayList<>();

        for (ValueSite site : scanValueAnnotations(JAVA_ROOT).sites()) {
            if (site.defaultValue() == null || site.defaultValue().contains("#{")) {
                continue;
            }
            String declared = yml.get(site.key());
            if (declared == null || !declared.startsWith("${") || !declared.endsWith("}")) {
                continue;
            }
            // 기본값을 선언하지 않은 placeholder(${ENV})는 비교할 짝이 없다.
            if (declared.indexOf(':') < 0) {
                continue;
            }
            String ymlDefault = placeholderDefault(declared);
            if (!site.defaultValue().equals(ymlDefault)) {
                violations.add(site.file() + " — " + site.key()
                        + ": 코드 기본값=" + site.defaultValue() + " / yml=" + ymlDefault);
            }
        }

        assertThat(violations)
                .as("yml placeholder 기본값이 항상 이기므로 어긋난 코드 기본값은 죽은 값이다 — "
                        + "둘을 함께 고칠 것:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }

    /**
     * ②·③이 비교하지 못한 코드 기본값의 수 = 0. 풀지 못한 상수를 건너뛰면 그 자리의 (키, 기본값) 짝이 통째로 빠져, 상수를
     * 바꿔도 build 가 깨지지 않는다.
     */
    @Test
    void everyPlaceholderExpressionResolves() throws IOException {
        List<String> unresolved = scanValueAnnotations(JAVA_ROOT).unresolved();

        assertThat(unresolved)
                .as("placeholder 에 이어 붙인 상수를 풀지 못해 기본값을 yml 과 비교하지 못했다 — 상수를 리터럴 하나로 "
                        + "선언하거나 기본값을 문자열로 적을 것:\n"
                        + String.join("\n", unresolved))
                .isEmpty();
    }

    // ========================== helpers ==========================

    private record ValueSite(String file, String key, String defaultValue) {
    }

    private record ValueScan(List<ValueSite> sites, List<String> unresolved) {
    }

    // 코드 기본값은 @Value 만이 아니라 placeholder 문자열을 받는 모든 자리(@Scheduled 의 fixedDelayString,
    // @RequestParam 의 defaultValue …)에 적힌다. annotation 이름으로 고르면 새 자리가 생길 때마다 그 기본값이
    // 조용히 census 에서 빠지므로, "${ 로 시작하는 문자열 식을 상수 이어 붙이기까지 전부 본다.
    private static final String STRING_TOKEN = "\"(?:[^\"\\\\\\n]|\\\\.)*\"";
    private static final String CONSTANT_TOKEN = "[A-Za-z_][\\w.]*";
    private static final Pattern PLACEHOLDER_EXPRESSION = Pattern.compile(
            "\"\\$\\{(?:[^\"\\\\\\n]|\\\\.)*\"(?:\\s*\\+\\s*(?:" + STRING_TOKEN + "|" + CONSTANT_TOKEN + "))*");
    private static final Pattern EXPRESSION_TOKEN = Pattern.compile(STRING_TOKEN + "|" + CONSTANT_TOKEN);
    private static final Pattern STRING_CONSTANT = Pattern.compile(
            "static\\s+final\\s+String\\s+(\\w+)\\s*=\\s*(" + STRING_TOKEN + ")\\s*;");
    // 숫자 상수도 문자열에 이어 붙으면 기본값이 된다 — Java 가 이어 붙일 때 쓰는 표기(1_048_576 → 1048576, 7_200_000L →
    // 7200000)로 바꿔 둔다. 리터럴 하나가 아닌 식(60 * 1000)은 풀지 않고 미해결로 남긴다.
    private static final Pattern PRIMITIVE_CONSTANT = Pattern.compile(
            "static\\s+final\\s+(int|long|short|byte|double|float|boolean)\\s+(\\w+)\\s*=\\s*([^;]+?)\\s*;");
    // type binding 의 기본값은 placeholder 가 아니라 @DefaultValue 에 있다 — 키는 prefix + kebab-case 인자 이름.
    private static final Pattern BINDING_PREFIX = Pattern.compile(
            "@ConfigurationProperties\\s*\\(\\s*(?:prefix\\s*=\\s*|value\\s*=\\s*)?\"([^\"]+)\"");
    private static final Pattern BINDING_DEFAULT = Pattern.compile(
            "@DefaultValue\\s*\\(\\s*\"([^\"]*)\"\\s*\\)\\s*(?:final\\s+)?[\\w.<>, ?\\[\\]]+?\\s+(\\w+)\\s*[,)]");

    private static ValueScan scanValueAnnotations(Path root) throws IOException {
        Map<Path, String> sources = new LinkedHashMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                if (p.toString().endsWith(".java")) {
                    sources.put(p, Files.readString(p, StandardCharsets.UTF_8));
                }
            }
        }
        Map<String, String> constants = new LinkedHashMap<>();
        for (Map.Entry<Path, String> e : sources.entrySet()) {
            String owner = e.getKey().getFileName().toString().replace(".java", "");
            Matcher m = STRING_CONSTANT.matcher(e.getValue());
            while (m.find()) {
                constants.put(owner + "." + m.group(1), m.group(2));
            }
            Matcher p = PRIMITIVE_CONSTANT.matcher(e.getValue());
            while (p.find()) {
                String value = concatenationText(p.group(1), p.group(3));
                if (value != null) {
                    constants.put(owner + "." + p.group(2), "\"" + value + "\"");
                }
            }
        }

        List<ValueSite> sites = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        for (Map.Entry<Path, String> e : sources.entrySet()) {
            String file = e.getKey().getFileName().toString();
            String owner = file.replace(".java", "");
            String src = e.getValue();
            Matcher m = PLACEHOLDER_EXPRESSION.matcher(src);
            while (m.find()) {
                String joined = joinExpression(m.group(), owner, constants);
                if (joined == null) {
                    unresolved.add(file + " — " + m.group().replaceAll("\\s+", " "));
                    continue;
                }
                for (String[] kv : parsePlaceholders(joined)) {
                    sites.add(new ValueSite(file, kv[0], kv[1]));
                }
            }
            Matcher prefix = BINDING_PREFIX.matcher(src);
            if (prefix.find()) {
                Matcher d = BINDING_DEFAULT.matcher(src);
                while (d.find()) {
                    sites.add(new ValueSite(file, prefix.group(1) + "." + kebab(d.group(2)), d.group(1)));
                }
            }
        }
        return new ValueScan(sites, unresolved);
    }

    /** {@code "${" + Owner.CONST + ":x}"} 를 한 문자열로. 풀 수 없는 상수가 하나라도 있으면 null. */
    private static String joinExpression(String expression, String owner, Map<String, String> constants) {
        StringBuilder out = new StringBuilder();
        Matcher t = EXPRESSION_TOKEN.matcher(expression);
        while (t.find()) {
            String token = t.group();
            if (!token.startsWith("\"")) {
                token = constants.get(token.contains(".") ? token : owner + "." + token);
                if (token == null) {
                    return null;
                }
            }
            out.append(token, 1, token.length() - 1);
        }
        return out.toString();
    }

    /** 숫자·boolean 리터럴이 문자열에 이어 붙을 때의 표기. 리터럴 하나가 아니면 null. */
    private static String concatenationText(String type, String literal) {
        String v = literal.replace("_", "");
        try {
            return switch (type) {
                case "int", "short", "byte" -> String.valueOf(integralValue(v).intValue());
                case "long" -> String.valueOf(integralValue(v.replaceFirst("[lL]$", "")));
                case "double" -> String.valueOf(Double.parseDouble(v));
                case "float" -> String.valueOf(Float.parseFloat(v));
                default -> v.equals("true") || v.equals("false") ? v : null;
            };
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long integralValue(String v) {
        return v.startsWith("0b") || v.startsWith("0B") ? Long.parseLong(v.substring(2), 2) : Long.decode(v);
    }

    private static String kebab(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }

    /**
     * {@code ${key:default}} 를 (key, default) 로. default 가 없으면 두 번째가 null. default 안에 다시 placeholder 가 있으면
     * 그 안쪽 (key, default) 도 낸다 — 바깥 key 가 yml 에 없을 때 실제로 쓰이는 것은 안쪽 key 의 기본값이다.
     */
    private static List<String[]> parsePlaceholders(String literal) {
        List<String[]> out = new ArrayList<>();
        int i = 0;
        while ((i = literal.indexOf("${", i)) >= 0) {
            int depth = 0;
            int j = i;
            while (j < literal.length()) {
                if (literal.startsWith("${", j)) {
                    depth++;
                    j += 2;
                    continue;
                }
                if (literal.charAt(j) == '}' && --depth == 0) {
                    break;
                }
                j++;
            }
            if (j >= literal.length()) {
                break;
            }
            String inner = literal.substring(i + 2, j);
            int sep = inner.indexOf(':');
            out.add(sep < 0
                    ? new String[]{inner, null}
                    : new String[]{inner.substring(0, sep), inner.substring(sep + 1)});
            if (sep >= 0 && inner.indexOf("${", sep) >= 0) {
                out.addAll(parsePlaceholders(inner.substring(sep + 1)));
            }
            i = j + 1;
        }
        return out;
    }

    @Test
    void noPlaceholderDefaultPointsAtADaquvHost() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Map.Entry<String, String> e : flattenYaml(YML).entrySet()) {
            String value = e.getValue();
            if (value != null && value.startsWith("${") && VENDOR_HOST.matcher(placeholderDefault(value)).find()) {
                violations.add(e.getKey() + " = " + value);
            }
        }

        assertThat(violations).as("배포가 값을 빠뜨리면 Daquv 호스트로 붙는다").isEmpty();
    }

    private static final Pattern VENDOR_HOST = Pattern.compile("(?i)(^|[/@.,])daquv\\.com");

    /** {@code ${ENV:기본값}} 의 기본값. 콜론이 없으면 기본값 없음이라 빈 문자열로 본다. */
    private static String placeholderDefault(String placeholder) {
        String inner = placeholder.substring(2, placeholder.length() - 1);
        int sep = inner.indexOf(':');
        return sep < 0 ? "" : inner.substring(sep + 1);
    }

    /**
     * yml 을 점 표기 leaf 맵으로. 리스트 항목·문서 구분자는 건너뛴다 — 설정 키 비교에만 쓰므로
     * 스칼라 leaf 면 충분하다.
     *
     * <p>함정: 주석은 {@code " #"}(공백+샵)에서만 잘라야 한다. 그냥 {@code '#'} 에서 자르면
     * {@code primary-color: "#5277f7"} 같은 색상값이 잘려나간다.
     */
    private static Map<String, String> flattenYaml(Path path) throws IOException {
        Map<String, String> paths = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();

        for (String raw : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("-")) {
                continue;
            }
            if (s.equals("---")) {
                names.clear();
                indents.clear();
                continue;
            }
            int colon = s.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String value = s.substring(colon + 1).strip();
            if (value.startsWith("#")) {
                value = "";
            } else {
                int hash = value.indexOf(" #");
                if (hash >= 0) {
                    value = value.substring(0, hash).strip();
                }
            }
            int indent = raw.length() - raw.stripLeading().length();
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                names.remove(names.size() - 1);
            }
            indents.add(indent);
            names.add(s.substring(0, colon).strip());
            paths.put(String.join(".", names), unquote(value));
        }

        // 자식이 있는 경로는 leaf 가 아니다 (값 자리가 비어 있을 뿐인 중간 node).
        Map<String, String> leaves = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : paths.entrySet()) {
            boolean hasChild = paths.keySet().stream().anyMatch(o -> o.startsWith(e.getKey() + "."));
            if (!hasChild) {
                leaves.put(e.getKey(), e.getValue());
            }
        }
        return leaves;
    }

    private static final Pattern TIER_COMMENT = Pattern.compile("^#\\s*L[12]\\b");

    /**
     * {@code # L1 —}/{@code # L2 —} 주석 바로 아래 처음 나오는 값 있는 키들. 주석과 값 없는 중간 node 를 건너 이어지고, 그
     * 사이에 다른 값 있는 키가 끼면 끊긴다 — 블록 하나에 tier 를 한 번 적은 곳은 첫 키만 잡힌다.
     */
    private static List<String> tieredYmlKeys(Path path) throws IOException {
        List<String> keys = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();
        boolean tagged = false;

        for (String raw : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("-")) {
                continue;
            }
            if (s.startsWith("#")) {
                tagged |= TIER_COMMENT.matcher(s).find();
                continue;
            }
            if (s.equals("---")) {
                names.clear();
                indents.clear();
                tagged = false;
                continue;
            }
            int colon = s.indexOf(':');
            if (colon < 0) {
                continue;
            }
            int indent = raw.length() - raw.stripLeading().length();
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                names.remove(names.size() - 1);
            }
            indents.add(indent);
            names.add(s.substring(0, colon).strip());
            String value = s.substring(colon + 1).strip();
            if (value.isEmpty() || value.startsWith("#")) {
                continue;
            }
            if (tagged) {
                keys.add(String.join(".", names));
            }
            tagged = false;
        }
        return keys;
    }

    private static String unquote(String v) {
        if (v.length() >= 2
                && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }
}
