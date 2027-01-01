package com.daquv.quvi.service.workflow;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * generation {@code prompt} 본문을 섹션(SYSTEM_PROMPT / MESSAGES / TOOLS)으로 가르는 순수 파서.
 *
 * <p>섹션 구분자는 persist 된 generation {@code prompt} 의 wire 포맷:
 * {@code ========== SECTION_NAME ==========} ('=' 10개 + 공백 + 이름 + 공백 + '=' 10개).
 * 생산자는 {@code GenerationRequestFormatter.sectionHeader} 이고 파서는 <b>둘</b>이다 — 여기와
 * {@code GenerationRequestParser.SECTION_HEADER}. 포맷을 바꾸면 셋이 함께 움직여야 한다.
 */
public final class WorkflowTraceFormat {

    private static final Pattern SECTION =
            Pattern.compile("^={10} (\\S+) ={10}$", Pattern.MULTILINE);

    private WorkflowTraceFormat() {}

    /** prompt 를 섹션명→내용 Map 으로 분리. 구분자가 없으면 빈 Map. */
    public static Map<String, String> parsePromptSections(String prompt) {
        Map<String, String> out = new LinkedHashMap<>();
        if (prompt == null || prompt.isBlank()) {
            return out;
        }
        Matcher m = SECTION.matcher(prompt);
        List<String> names = new ArrayList<>();
        List<Integer> headerStarts = new ArrayList<>();
        List<Integer> contentStarts = new ArrayList<>();
        while (m.find()) {
            names.add(m.group(1));
            headerStarts.add(m.start());
            contentStarts.add(m.end());
        }
        for (int i = 0; i < names.size(); i++) {
            int contentStart = contentStarts.get(i);
            int contentEnd = (i + 1 < names.size()) ? headerStarts.get(i + 1) : prompt.length();
            out.put(names.get(i), prompt.substring(contentStart, contentEnd).strip());
        }
        return out;
    }
}
