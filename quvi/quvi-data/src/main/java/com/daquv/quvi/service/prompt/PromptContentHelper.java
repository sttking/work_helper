package com.daquv.quvi.service.prompt;

import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Prompt 본문(@Transient) ↔ text_store 동기화.
 *
 * <p>키는 언제나 prompt 행의 id 다 — version 이 갈려도 행이 갈리므로 본문 저장소는 하나면 된다
 * (오버레이 표가 없어지면서 {@code PROMPT_BRANCH} 갈래가 사라졌다).
 */
@Service
@RequiredArgsConstructor
public class PromptContentHelper {

    private static final String FIELD = "content";
    private static final TextStoreEntityType TYPE = TextStoreEntityType.PROMPT_MAIN;

    private final TextStoreService textStoreService;

    public String read(Long promptId) {
        return textStoreService.read(TYPE, String.valueOf(promptId), FIELD);
    }

    public Map<Long, String> readBatch(List<Long> promptIds) {
        if (promptIds.isEmpty()) return Map.of();
        List<String> idStrings = promptIds.stream().map(String::valueOf).toList();
        Map<String, String> raw = textStoreService.readBatch(TYPE, idStrings, FIELD);
        Map<Long, String> result = new HashMap<>(raw.size());
        for (Map.Entry<String, String> e : raw.entrySet()) {
            result.put(Long.valueOf(e.getKey()), e.getValue());
        }
        return result;
    }

    /** @param content null·빈 문자열은 거부 — 본문 없는 prompt 는 node 가 조용히 빈 지시로 돈다. */
    public void write(Long promptId, String content) {
        if (content == null || content.isEmpty()) {
            throw new IllegalArgumentException(
                    "Prompt content must not be null or empty (promptId=" + promptId + ")");
        }
        textStoreService.write(TYPE, String.valueOf(promptId), FIELD, content);
    }

    public void delete(Long promptId) {
        textStoreService.deleteByEntity(TYPE, String.valueOf(promptId));
    }

    public void populate(List<PromptMain> prompts) {
        if (prompts.isEmpty()) return;
        List<String> ids = prompts.stream().map(p -> String.valueOf(p.getId())).toList();
        Map<String, String> contentMap = textStoreService.readBatch(TYPE, ids, FIELD);
        for (PromptMain p : prompts) {
            String c = contentMap.get(String.valueOf(p.getId()));
            if (c != null) p.setContent(c);
        }
    }
}
