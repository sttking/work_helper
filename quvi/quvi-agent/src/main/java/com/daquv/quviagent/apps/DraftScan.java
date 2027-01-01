package com.daquv.quviagent.apps;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 초안의 글에서 읽어 내는 두 가지 — 초안이 호스트에 literal 이름으로 보내는 도구 호출과, 바깥 주소를 가리키는 자원 참조.
 *
 * <p>함정: 이 검사는 쓴 글을 읽는 것이라 계산해 만든 이름·주소는 못 본다. 그래서 저장의 거절은 에이전트에게 고칠 단서를 주는 것이고
 * 막는 쪽은 아니다 — 선언에 없는 호출은 호스트가 부를 때(QAP-I1)·바깥 주소는 샌드박스의 CSP 가 거절한다.
 */
public final class DraftScan {

    private static final String OUTSIDE = "(?:https?:)?//";
    // 자원을 싣는 자리만 본다 — 링크(<a href>)는 불러오는 것이 아니라 사람이 누르는 것이다.
    // 묶음(group)이 있는 패턴은 그 묶음만 알린다 — 앞의 긴 이름 목록에 밀려 주소가 잘려 나가지 않게.
    private static final List<Pattern> OUTSIDE_REFERENCES = List.of(
            Pattern.compile("\\b(?:src|srcset|poster|action|formaction)\\s*=\\s*[\"']?\\s*" + OUTSIDE + "[^\\s\"'>]*",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("<link\\b[^>]*?\\bhref\\s*=\\s*[\"']?\\s*" + OUTSIDE + "[^\\s\"'>]*",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\burl\\(\\s*[\"']?\\s*" + OUTSIDE + "[^\\s\"')]*", Pattern.CASE_INSENSITIVE),
            Pattern.compile("@import\\s+[\"']\\s*" + OUTSIDE + "[^\\s\"';]*", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bimport\\s*\\(\\s*[\"'`]\\s*(?:https?:|//)[^\\s\"'`)]*"),
            // 문장이 시작하는 자리의 import·export 만 — 글 속의 "import … from" 은 싣는 것이 아니다.
            Pattern.compile("(?:^|[;{}>]|\\*/)[ \\t]*(import\\s*[\"']\\s*" + OUTSIDE + "[^\\s\"']*)", Pattern.MULTILINE),
            Pattern.compile("(?:^|[;{}>]|\\*/)[ \\t]*(?:import|export)\\b[^;\"'`()=<>]*?\\b(from\\s*[\"']\\s*" + OUTSIDE
                    + "[^\\s\"']*)", Pattern.MULTILINE),
            // import map 의 주소마다 한 번 — \G 가 같은 <script> 안에서 앞의 것에 이어 찾는다.
            Pattern.compile("(?:<script\\b[^>]*\\btype\\s*=\\s*[\"']?\\s*importmap\\b[^>]*>|(?!^)\\G)[^<]*?"
                    + "(\"[^\"<]*\"\\s*:\\s*\"\\s*" + OUTSIDE + "[^\\s\"<]*)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(?:fetch|importScripts|sendBeacon|WebSocket|EventSource)\\s*\\(\\s*[\"'`]\\s*(?:(?:https?|wss?):|//)"
                    + "[^\\s\"'`)]*"),
            Pattern.compile("\\.open\\(\\s*[\"'][A-Za-z]+[\"']\\s*,\\s*[\"'`]\\s*" + OUTSIDE + "[^\\s\"'`)]*"),
            Pattern.compile("\\.src\\s*=\\s*[\"'`]\\s*" + OUTSIDE + "[^\\s\"'`;]*"));

    // CallDataEndpoint 의 선언은 읽기만 하는 ReadDataEndpoint 의 선언을 품는다 — 읽기는 그 선언이 이미 허락한 것의 일부다.
    private static final String CALL_DATA_ENDPOINT = "CallDataEndpoint";
    static final String READ_DATA_ENDPOINT = "ReadDataEndpoint";

    // 데이터 서버가 내는 id 의 모양이다.
    private static final Pattern DATA_ENDPOINT_ID = Pattern.compile("\\bendpoint-[0-9a-f]{12}\\b");

    // 데이터 표({@code report-datasets.js})에 dataset 이 하나라도 있다.
    private static final Pattern HAS_DATASET = Pattern.compile("\"datasets\"\\s*:\\s*\\{\\s*\"");

    private DraftScan() {
    }

    /** 선언이 이 도구를 부르게 허락하는가 — 직접 선언했거나 {@code ReadDataEndpoint} 를 {@code CallDataEndpoint} 선언이 품는다. */
    static boolean declares(Set<String> declared, String tool) {
        return declared.contains(tool) || READ_DATA_ENDPOINT.equals(tool) && declared.contains(CALL_DATA_ENDPOINT);
    }

    /**
     * 앱이 id 나 도구 이름으로 부르는 Data Endpoint — manifest 가 적은 것(적지 않았으면 묶음의 글에 나오는 것)과 이름 있는 도구로 선언한 것. 데이터 표면의 도구를
     * 선언하지 않은 앱은 아무것도 못 부르므로 비어 있다. 누구의 것인지, 누구에게 공유됐는지는 데이터 서버만 안다.
     */
    static List<String> dataEndpoints(Map<String, String> files, AppManifest manifest) {
        List<String> declared = manifest.tools().getOrDefault(ReportConversions.DATA_SERVER, List.of());
        Set<String> out = new LinkedHashSet<>();
        if (declares(Set.copyOf(declared), READ_DATA_ENDPOINT)) {
            out.addAll(manifest.dataEndpoints());
            // 목록이 있으면 호스트가 그 밖의 id 를 거절한다(QAP-C19) — 글에만 있는 것은 부르지 못한다.
            if (manifest.dataEndpoints().isEmpty()) {
                out.addAll(namedDataEndpoints(files));
            }
        }
        declared.stream().filter(tool -> tool.startsWith(AppTransfers.ENDPOINT_TOOL_PREFIX)).forEach(out::add);
        return List.copyOf(out);
    }

    /** 글에 literal 로 나오는 Data Endpoint 의 id — manifest 를 뺀 모든 파일에서 나온 것의 합집합이다. */
    static Set<String> namedDataEndpoints(Map<String, String> files) {
        Set<String> out = new LinkedHashSet<>();
        files.forEach((path, text) -> {
            if (!path.equals(Bundle.MANIFEST)) {
                Matcher m = DATA_ENDPOINT_ID.matcher(text);
                while (m.find()) {
                    out.add(m.group());
                }
            }
        });
        return out;
    }

    /** 묶음 안의 글이 literal 로 부르는 도구 이름 — manifest 를 뺀 모든 파일에서 나온 것의 합집합이다. */
    static Set<String> calledTools(Map<String, String> files) {
        Set<String> out = new LinkedHashSet<>();
        files.forEach((path, text) -> {
            if (!path.equals(Bundle.MANIFEST)) {
                out.addAll(DraftToolCalls.names(text));
            }
        });
        return out;
    }

    /** 보고서에서 옮긴 페이지이고 읽을 dataset 이 있는가 — 호환 층은 도구 이름을 변수로 건네 {@link #calledTools} 가 못 본다. */
    static boolean readsReportDatasets(Map<String, String> files) {
        return files.getOrDefault("index.html", "").contains(ReportBundles.COMPAT_FILE)
                && HAS_DATASET.matcher(files.getOrDefault(ReportBundles.DATASETS_FILE, "")).find();
    }

    /** 선언 가운데 묶음의 글에 아직 나오는 것 — 초안이 더는 부르지 않는 도구의 선언을 물려받지 않는다. */
    static Map<String, List<String>> stillMentioned(Map<String, byte[]> files, Map<String, List<String>> tools) {
        Map<String, String> texts = new LinkedHashMap<>();
        files.forEach((path, bytes) -> texts.put(path, new String(bytes, StandardCharsets.UTF_8)));
        Map<String, List<String>> out = new LinkedHashMap<>();
        tools.forEach((server, names) -> {
            List<String> gone = neverMentioned(texts, Set.copyOf(names));
            List<String> kept = names.stream().filter(name -> !gone.contains(name)).toList();
            if (!kept.isEmpty()) {
                out.put(server, kept);
            }
        });
        return out;
    }

    /** 이름이 manifest 를 뺀 어느 파일의 글에도 나오지 않는 것 — 부르지 않는 도구를 선언해 앱의 문을 넓히지 못하게 한다. */
    static List<String> neverMentioned(Map<String, String> files, Set<String> declared) {
        List<String> out = new ArrayList<>();
        for (String tool : declared) {
            // CallDataEndpoint 를 선언하고 읽기만 하는 초안은 ReadDataEndpoint 만 쓴다 — 그것도 그 선언을 쓴 것이다.
            boolean seen = files.entrySet().stream().anyMatch(f -> !f.getKey().equals(Bundle.MANIFEST)
                    && (f.getValue().contains(tool)
                    || CALL_DATA_ENDPOINT.equals(tool) && f.getValue().contains(READ_DATA_ENDPOINT)));
            if (!seen) {
                out.add(tool);
            }
        }
        return out;
    }

    /** 바깥 주소를 가리키는 자원 참조 — {@code 파일: 참조} 한 줄씩, 많으면 앞의 몇 개만. */
    public static List<String> outsideReferences(Map<String, String> files, int limit) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> file : files.entrySet()) {
            if (file.getKey().equals(Bundle.MANIFEST)) {
                continue;
            }
            for (Pattern pattern : OUTSIDE_REFERENCES) {
                Matcher m = pattern.matcher(file.getValue());
                while (m.find()) {
                    String found = m.group(m.groupCount()).strip();
                    out.add(file.getKey() + ": " + (found.length() > 120 ? found.substring(0, 120) + "…" : found));
                    if (out.size() >= limit) {
                        return out;
                    }
                }
            }
        }
        return out;
    }
}
