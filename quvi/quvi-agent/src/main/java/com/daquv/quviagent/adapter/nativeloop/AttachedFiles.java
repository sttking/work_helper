package com.daquv.quviagent.adapter.nativeloop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.Workspace;

/**
 * 말과 함께 보낸 첨부 — 말풍선 아래 칩과, 이번 답에 쓰지 못한 첨부를 사람에게 알리는 줄(quvi
 * {@code Nl2sqlComponentFactory#stageAttachments}). 올린 파일을 모델에게 말하는 구획은 프롬프트 조립의 것이다.
 */
final class AttachedFiles {

    private AttachedFiles() {
    }

    /** 말풍선 아래 칩 — 보낸 이름 그대로, 작업 공간에 있으면 크기와 함께. */
    static List<Entry.Attached> sent(List<String> names, List<Workspace.Entry> files) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        Map<String, Long> sizes = new HashMap<>();
        files.forEach(e -> sizes.put(e.name(), e.sizeBytes()));
        return names.stream().map(n -> new Entry.Attached(n, sizes.get(n))).toList();
    }

    /**
     * 이번 답에 쓰지 못한 첨부를 사람에게 알리는 줄들 — 없으면 빈 목록.
     *
     * @param workspace 이 턴에 작업 공간이 서는가. 서지 않으면 보낸 첨부 전부가 쓰이지 않는다
     * @param files     이 턴이 보는 작업 공간의 파일. 대화를 만든 사람이 아닌 사람의 턴에는 비어 있다(SBX-I8)
     * @param language  말한 사람의 화면 언어
     */
    static List<String> notices(List<String> names, boolean workspace, List<Workspace.Entry> files, String language) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        // 말하지 않으면 사람은 그 파일을 보고 답했다고 믿는다.
        if (!workspace) {
            return List.of(Words.in(language, "files.noWorkspace"));
        }
        List<String> placed = files.stream().map(Workspace.Entry::name).toList();
        List<String> out = new ArrayList<>();
        for (String name : names) {
            if (!placed.contains(name)) {
                out.add(Words.in(language, "files.notStaged", "name", name));
            }
        }
        return out;
    }
}
