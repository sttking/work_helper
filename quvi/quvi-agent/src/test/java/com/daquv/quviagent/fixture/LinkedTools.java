package com.daquv.quviagent.fixture;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.llm.dto.LlmRequest;

/**
 * 한 요청이 모델 앞에 둔 도구 전부 — 정의째 실린 것과 system prompt 의 이름 목록({@code # Deferred tools})에 선 것. 어느 도구가 "붙어
 * 있는가" 를 물을 때 쓴다. 정의째 실린 것만 보려면 {@code request.getTools()} 를 읽는다.
 */
public final class LinkedTools {

    private static final String HEAD = "# Deferred tools\n";

    private LinkedTools() {
    }

    public static List<String> of(LlmRequest request) {
        List<String> names = new ArrayList<>();
        if (request.getTools() != null) {
            request.getTools().forEach(t -> names.add(t.getName()));
        }
        String system = request.getSystemPrompt() == null ? "" : request.getSystemPrompt();
        int head = system.indexOf(HEAD);
        if (head < 0) {
            return names;
        }
        // 머리 다음 한 줄은 안내문이고, 그 뒤로 "- 묶음: 이름, 이름 — 질문" 줄과 "  - 이름 — 첫 문장" 줄이 이어진다.
        String[] lines = system.substring(head).split("\n");
        for (int i = 2; i < lines.length && lines[i].strip().startsWith("- "); i++) {
            String line = lines[i].strip().substring(2);
            boolean nested = lines[i].startsWith("  - ");
            if (!nested && line.endsWith(":")) {
                continue;
            }
            String list = nested ? line : line.contains(": ") ? line.substring(line.indexOf(": ") + 2) : line;
            int when = list.indexOf(" — ");
            for (String name : (when < 0 ? list : list.substring(0, when)).split(", ")) {
                names.add(name.strip());
            }
        }
        return names;
    }
}
