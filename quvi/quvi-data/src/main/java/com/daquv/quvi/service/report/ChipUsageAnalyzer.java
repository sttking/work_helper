package com.daquv.quvi.service.report;

import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.dto.report.ChipUsageReference;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * iframe HTML/JS 안에서 사용 중인 dataset_N 의 N 집합을 추출.
 *
 * <p>LLM 이 작성한 코드의 fetch URL 은 항상 literal 이지 않다 (예:
 * {@code `/api/datasets/${id}`} 처럼 동적 조립). 따라서 fetch URL 만 grep 하면
 * false negative 가 발생한다. 대신 보고서 코드가 dataset 을 {@code dataset_N}
 * 식별자로 부르므로(WorkspaceHtmlData), 그 식별자
 * 자체가 코드 어디에 등장하든 — fetch URL, 함수 인자, 비구조화 변수, store 접근, 객체 key —
 * 단어 경계 기반 regex 로 catch 한다.
 *
 * <p>false positive 우려: 다른 변수명(예: {@code mydataset_3})에 substring 으로 포함된
 * 경우는 단어 경계가 막아준다. 주석의 {@code "Dataset 3"} 같은 자연어 표기도 매치 안 됨
 * (literal {@code dataset_N} 만 매치).
 */
public final class ChipUsageAnalyzer {

    private static final Pattern DATASET_REF = Pattern.compile("\\bdataset_(\\d+)\\b");

    private ChipUsageAnalyzer() {}

    /** templateSource 안에서 참조된 dataset_N 의 N 집합 (insertion order). */
    public static Set<Integer> extractUsedIndices(String templateSource) {
        if (templateSource == null || templateSource.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Integer> indices = new LinkedHashSet<>();
        Matcher m = DATASET_REF.matcher(templateSource);
        while (m.find()) {
            try {
                indices.add(Integer.parseInt(m.group(1)));
            } catch (NumberFormatException ignored) {
                // (\d+) 는 int 범위를 넘을 수 있다 (예: dataset_99999999999) — 그런 chip 은 없으니 건너뛴다
            }
        }
        return indices;
    }

    /** 특정 idx 가 templateSource 안에서 단어 경계로 등장한 횟수. */
    public static int countReferences(String templateSource, int targetIndex) {
        if (templateSource == null || templateSource.isEmpty()) return 0;
        int count = 0;
        Matcher m = DATASET_REF.matcher(templateSource);
        while (m.find()) {
            try {
                if (Integer.parseInt(m.group(1)) == targetIndex) count++;
            } catch (NumberFormatException ignored) {
                // int 범위 밖 숫자는 어떤 chip 도 가리키지 않는다
            }
        }
        return count;
    }

    /**
     * 특정 idx 가 등장하는 위치를 (file, line, snippet) 단위로 수집.
     *
     * <p>templateSource 가 VFS JSON 이면 파일별로 풀어 분석하고, 단일 HTML (자동 wrap)
     * 이면 {@code index.html} 한 파일로 처리. snippet 은 사용자 표시용 — 한 줄에서
     * 매치 주변 ~120자 까지 추출 (라인 너무 길면 truncate).
     */
    public static List<ChipUsageReference> findReferences(String templateSource, int targetIndex) {
        if (templateSource == null || templateSource.isEmpty()) return List.of();
        Pattern p = Pattern.compile("\\bdataset_" + targetIndex + "\\b");

        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(templateSource);
        Map<String, String> files = vfs.snapshot();
        if (files.isEmpty()) return List.of();

        return scan(files, p);
    }

    /**
     * <b>컬럼명</b> 단위 참조 위치 수집 — chip 의 SQL 이 수정돼 사라지는 컬럼이 view spec 안에서
     * 실제로 쓰이는지 판정한다. {@link #findReferences}(dataset_N 참조)의 형제이며 패턴만 다르다.
     *
     * <p>경계 판정에 {@code \b} 를 쓰지 않는다 — 한글 컬럼명은 {@code \w} 가 아니라서 {@code \b}
     * 의 의미가 뒤집혀 매치가 어긋난다. 대신 identifier 문자 lookaround 로 직접 막는다
     * (예: {@code SALES_AMT} 가 {@code TOTAL_SALES_AMT} 안에서 매치되지 않게).
     *
     * <p>주석·문자열 안의 등장도 매치된다(오탐). chip 삭제 영향도와 같은 성격 — 사용자에게
     * 그대로 보여줘 판단을 맡기는 목록이다.
     *
     * @return 컬럼 → 참조 위치. 참조가 하나도 없는 컬럼은 key 자체가 없다 (인자 순서 보존).
     */
    public static Map<String, List<ChipUsageReference>> findColumnReferences(
            String templateSource, Collection<String> columns) {
        if (templateSource == null || templateSource.isEmpty()
                || columns == null || columns.isEmpty()) {
            return Map.of();
        }
        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(templateSource);
        Map<String, String> files = vfs.snapshot();
        if (files.isEmpty()) return Map.of();

        Map<String, List<ChipUsageReference>> out = new LinkedHashMap<>();
        for (String column : columns) {
            if (column == null || column.isBlank()) continue;
            Pattern p = Pattern.compile(
                    "(?<![\\p{L}\\p{N}_])" + Pattern.quote(column) + "(?![\\p{L}\\p{N}_])");
            List<ChipUsageReference> refs = scan(files, p);
            if (!refs.isEmpty()) out.put(column, refs);
        }
        return out;
    }

    private static List<ChipUsageReference> scan(Map<String, String> files, Pattern p) {
        List<ChipUsageReference> refs = new ArrayList<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            String content = entry.getValue();
            if (content == null || content.isEmpty()) continue;
            String[] lines = content.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                Matcher m = p.matcher(lines[i]);
                if (m.find()) {
                    refs.add(new ChipUsageReference(
                            entry.getKey(), i + 1, snippet(lines[i], m.start())));
                }
            }
        }
        return refs;
    }

    private static final int SNIPPET_WINDOW = 80;
    private static final int SNIPPET_MAX = 160;

    private static String snippet(String line, int matchStart) {
        if (line == null) return "";
        String trimmed = line.strip();
        if (trimmed.length() <= SNIPPET_MAX) return trimmed;
        // 매치 위치 주변으로 window — strip 이전 기준 offset 이라 단순히 substring 으로 절단.
        int start = Math.max(0, matchStart - SNIPPET_WINDOW / 2);
        int end = Math.min(line.length(), start + SNIPPET_MAX);
        String head = start > 0 ? "..." : "";
        String tail = end < line.length() ? "..." : "";
        return head + line.substring(start, end).strip() + tail;
    }

}
