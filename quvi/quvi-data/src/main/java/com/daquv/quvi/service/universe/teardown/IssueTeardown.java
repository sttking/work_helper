package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.repository.IssueRepository;
import com.daquv.quvi.service.issue.AnswerBranchService;
import com.daquv.quvi.service.issue.IssueService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** Issue 와 Branch 기억, 그리고 신고 Issue 의 신고자 쪽. */
@Component
@RequiredArgsConstructor
public class IssueTeardown implements UniverseTeardownStep {

    private final AnswerBranchService answerBranchService;
    private final IssueService issueService;
    private final IssueRepository issueRepository;
    private final EntityManager entityManager;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.issues(issueRepository.countByUniverseId(universeId))
                .vocReporterRecords(countReporterSide(universeId))
                .rememberedBranches(answerBranchService.rememberedCount(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(
                () -> answerBranchService.deleteUniverse(universeId),
                // 신고자 쪽 행은 신고 Issue 를 가리킨다 — 한 단위에 둬야 끊긴 해체가 어느 한쪽만 남기지 않는다.
                () -> {
                    deleteReporterSide(universeId);
                    issueService.deleteUniverse(universeId);
                });
    }

    // chat repository·service bean 이 아니라 entity 로 세고 지운다 — 그 bean 은 quvi.chat.enabled 를 끄면 없지만, 켰던 시절의 신고
    // 행은 남아 있다. 여기서 건너뛰면 다시 켰을 때 가리키는 Issue 가 없는 신고가 신고자 목록에 선다. entity 는 flag 와
    // 무관하게 늘 등록된다.
    private void deleteReporterSide(Long universeId) {
        List<ChatVoc> vocs = entityManager
                .createQuery("SELECT v FROM QuviChatVoc v WHERE v.universeId = :universeId", ChatVoc.class)
                .setParameter("universeId", universeId)
                .getResultList();
        for (ChatVoc voc : vocs) {
            entityManager.createQuery("DELETE FROM QuviChatTextStore t "
                            + "WHERE t.entityType = :entityType AND t.entityId = :entityId")
                    .setParameter("entityType", ChatTextStoreEntityType.VOC.code())
                    .setParameter("entityId", String.valueOf(voc.getVocId()))
                    .executeUpdate();
            entityManager.remove(voc);
        }
    }

    private long countReporterSide(Long universeId) {
        return entityManager
                .createQuery("SELECT COUNT(v) FROM QuviChatVoc v WHERE v.universeId = :universeId", Long.class)
                .setParameter("universeId", universeId)
                .getSingleResult();
    }
}
