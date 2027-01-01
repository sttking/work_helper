package com.daquv.quvi.migration.boot;

import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.chat.service.ChatVocService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Issue 가 생기기 전에 들어온 신고를 신고 Issue(kind VOC)로 옮긴다 — 운영자가 신고를 보는 자리가 Issue 하나라, 옮기지 않은
 * 신고는 운영자에게 보이지 않는다. 대화와 그 시각을 옮기고, 답변된 신고는 닫힌 Issue 로 둔다.
 *
 * <p>계약 — 멱등: Issue 가 빈 신고만 읽고 한 건씩 자기 트랜잭션에서 옮긴다. 한 건이 실패해도 나머지는 옮기고, 실패한 건은
 * 다음 기동에 다시 읽힌다. 옛 대화 자리(text store 의 {@code VOC/thread}·{@code VOC/answer})는 지우지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class VocIssueMigration implements ApplicationRunner {

    private final ChatVocRepository chatVocRepository;
    private final ChatVocService chatVocService;

    @Override
    public void run(ApplicationArguments args) {
        int moved = 0;
        for (Long vocId : chatVocRepository.findIdsWithoutIssue()) {
            try {
                if (chatVocService.migrate(vocId)) {
                    moved++;
                }
            } catch (Exception e) {
                log.error("[VocIssue] 이관 실패: vocId={}", vocId, e);
            }
        }
        if (moved > 0) {
            log.info("[VocIssue] 신고 {}건을 Issue 로 옮겼다", moved);
        }
    }
}
