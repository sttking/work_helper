package com.daquv.quvi.service.nl2sql;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * mock {@link TextStoreService} 의 {@code readBatchMultiField} 가 field 별 {@code readBatch} stub 을 모아 답하게 한다 — 테스트는
 * field 하나씩 stub 하고 코드는 여러 field 를 한 번에 읽는다. 요청한 id 밖의 값은 돌려주지 않는다.
 */
final class TextStoreMultiFieldStub {

    private TextStoreMultiFieldStub() {
    }

    static void install(TextStoreService textStoreService) {
        when(textStoreService.readBatchMultiField(any(), anyList(), anyList())).thenAnswer(inv -> {
            TextStoreEntityType type = inv.getArgument(0);
            List<String> ids = inv.getArgument(1);
            List<String> fieldNames = inv.getArgument(2);
            Map<String, Map<String, String>> out = new LinkedHashMap<>();
            for (String field : fieldNames) {
                Map<String, String> byId = textStoreService.readBatch(type, ids, field);
                if (byId == null) {
                    continue;
                }
                byId.forEach((id, text) -> {
                    if (ids.contains(id)) {
                        out.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(field, text);
                    }
                });
            }
            return out;
        });
    }
}
