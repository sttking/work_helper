package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssueVoc;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Pull Request 를 참조만 하는 Issue 는 그 Branch 가 merge 돼도 열린 채 남는다. 한 Issue 가 같은 Branch 를
 * 닫는 연결과 참조로 함께 가리키지 않는다: 다른 쪽으로 다시 이으면 앞의 연결을 빼고 그 자리에 선다. 참조도 이 Universe 의
 * Branch 만 받고, Pull Request 쪽에서는 닫음·참조 모두가 보인다. 신고 Issue 는 닫는 연결을 어느 자리에서도 받지 않고 참조만 받는다.
 *
 * Rule: ISS-C6, ISS-I6
 */
class IssuePullRequestRefDoesNotCloseTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_101L;

    @Autowired private IssueService issueService;
    @Autowired private LayerVersionRepository versionRepository;

    private final IssueService.Actor me = new IssueService.Actor("ref-me", UNIVERSE, false);

    @Test
    void 참조한_Issue_는_merge_로_닫히지_않는다() {
        LayerVersion branch = branch(UNIVERSE, "ref-only");
        Long refs = create("참조만", "PULL_REQUEST_REF", branch).id();
        Long closes = create("닫음", "PULL_REQUEST", branch).id();

        assertThat(issueService.linkedTo(me, branch.getVersionId())).extracting(IssueDto::id)
                .containsExactly(refs, closes);

        assertThat(issueService.closeMergedInCurrentTransaction(branch.getVersionId(), "approver-1")).isEqualTo(1);
        assertThat(issueService.get(UNIVERSE, refs).state()).isEqualTo("OPEN");
        assertThat(issueService.get(UNIVERSE, closes).state()).isEqualTo("CLOSED");
    }

    @Test
    void 같은_Branch_를_다른_쪽으로_이으면_앞의_연결을_바꿔_끼운다() {
        LayerVersion branch = branch(UNIVERSE, "swap");
        String ref = String.valueOf(branch.getVersionId());
        Long id = create("Branch 로 시작", "BRANCH", branch).id();

        IssueDto asRef = issueService.link(me, id, new IssueLinkRequest("PULL_REQUEST_REF", ref, null));
        assertThat(asRef.links()).extracting(IssueLinkDto::type).containsExactly("PULL_REQUEST_REF");
        assertThat(issueService.closeMergedInCurrentTransaction(branch.getVersionId(), "approver-1")).isZero();

        IssueDto asClose = issueService.link(me, id, new IssueLinkRequest("PULL_REQUEST", ref, null));
        assertThat(asClose.links()).extracting(IssueLinkDto::type).containsExactly("PULL_REQUEST");
        assertThat(asClose.events()).filteredOn(e -> "UNLINKED".equals(e.type())).hasSize(2);

        IssueDto again = issueService.link(me, id, new IssueLinkRequest("PULL_REQUEST", ref, null));
        assertThat(again.links()).hasSize(1);
        assertThat(again.events()).hasSameSizeAs(asClose.events());
    }

    @Test
    void 초안_카드가_같은_Branch_를_두_쪽으로_이으면_나중_것만_남는다() {
        LayerVersion branch = branch(UNIVERSE, "draft-both");
        String ref = String.valueOf(branch.getVersionId());
        IssueCreateRequest both = new IssueCreateRequest("닫고 참조", null, "SEMANTIC_LAYER", null, null,
                List.of(new IssueLinkRequest("BRANCH", ref, null), new IssueLinkRequest("PULL_REQUEST_REF", ref, null)),
                false, "draft-" + UUID.randomUUID());

        assertThat(issueService.draft(me, both).links()).extracting(IssueLinkRequest::type)
                .containsExactly("PULL_REQUEST_REF");
        IssueDto created = issueService.create(me, both);
        assertThat(created.links()).extracting(IssueLinkDto::type).containsExactly("PULL_REQUEST_REF");
        assertThat(issueService.closeMergedInCurrentTransaction(branch.getVersionId(), "approver-1")).isZero();
    }

    @Test
    void 남의_Universe_의_Pull_Request_는_참조할_수_없다() {
        LayerVersion foreign = branch(930_102L, "their-pr");

        assertThatThrownBy(() -> create("남의 PR", "PULL_REQUEST_REF", foreign))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 신고_Issue_는_닫는_연결을_받지_않고_참조만_받는다() {
        LayerVersion branch = branch(UNIVERSE, "voc-fix");
        String ref = String.valueOf(branch.getVersionId());
        Long voc = issueService.openVoc(UNIVERSE, me.userId(), new IssueVoc(3L, me.userId(), null, null, "Q: 매출"),
                "신고", "[사유] x", null, List.of(), null);

        for (String closing : List.of("BRANCH", "PULL_REQUEST")) {
            // 제품 어휘는 거절 문구에서도 번역하지 않는다 — Issue 화면이 이 종류를 VOC 로 부른다.
            assertThatThrownBy(() -> issueService.link(me, voc, new IssueLinkRequest(closing, ref, null)))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("VOC Issue");
            assertThatThrownBy(() -> issueService.editDraft(me, voc, null, List.of(new IssueLinkRequest(closing, ref, null))))
                    .isInstanceOf(BusinessException.class);
        }
        IssueDto linked = issueService.link(me, voc, new IssueLinkRequest("PULL_REQUEST_REF", ref, null));
        assertThat(linked.links()).extracting(IssueLinkDto::type).contains("PULL_REQUEST_REF");
    }

    private IssueDto create(String title, String linkType, LayerVersion branch) {
        return issueService.create(me, new IssueCreateRequest(title, null, "SEMANTIC_LAYER", null, null,
                List.of(new IssueLinkRequest(linkType, String.valueOf(branch.getVersionId()), null)), false, "draft-" + UUID.randomUUID()));
    }

    private LayerVersion branch(Long universeId, String name) {
        return versionRepository.save(LayerVersion.builder().universeId(universeId).version(1)
                .branchName(name).status(LayerVersionStatus.ACTIVE).createdBy("ref-me").build());
    }
}
