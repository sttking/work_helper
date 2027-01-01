package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 질문한 사람이 그 결과에 Permit 를 쥐고 있으면, 그 사람이 여는 표 page 와 내려받기에서 Hide from users·Hide on
 * screens 컬럼은 원본이고 Hide from everyone 컬럼은 가려진 채다. Permit 가 없거나(끝난 것 포함) 남의 것이거나 질문한 사람이 아닌 사람이
 * 읽으면 읽는 사람의 역할대로 가린다. Permit 를 쓴 일은 그 쓰임을 판정한 Permit 를 적어 한 줄씩 남고(판정 뒤 행을 읽는 사이에 끝이 지나도),
 * 쓰지 않은 읽기와 관문이 거절한 내려받기는 남기지 않는다. 풀 것이 없는 결과는 신청할 수 없다.
 *
 * Rule: DM-O14, AP-I9
 */
class PermitLiftsMaskingOverOwnRowsTest extends PermitOverStoredResultTest {

    @Autowired DefaultReleaseTargets targets;

    @Test
    void aHolderSeesHideFromUsersAndHideOnScreensColumnsAsTheyAreAndHideFromEveryoneStaysMasked() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);

        Nl2sqlResultPageDto page = rows().pageForAsker(workflowId, 0, 0, 10);

        assertThat(page.getRows().get(0)).containsExactly(NAME, MEMO, MASKED, DEPT);
        assertThat(permitUses(asker)).hasSize(1);
    }

    @Test
    void aTablePageReleasedUnderAPermitThatEndsBeforeTheUseIsRecordedStillLeavesItsLine() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 1);
        actAs(asker);
        long permit = permitService().maskingReleasePermit(asker, workflowId, ITEM).orElseThrow();

        assertThat(rowsWhosePermitEndsRightAfterItIsJudged().pageForAsker(workflowId, 0, 0, 10).getRows().get(0))
                .containsExactly(NAME, MEMO, MASKED, DEPT);

        assertThat(permitUses(asker)).singleElement()
                .satisfies(l -> assertThat(l.getTarget()).isEqualTo(ApprovalAuditTrail.requestTarget(permit)));
    }

    @Test
    void aDownloadReleasedUnderAPermitThatEndsBeforeTheUseIsRecordedStillLeavesItsLine() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 1);
        actAs(asker);
        long permit = permitService().maskingReleasePermit(asker, workflowId, ITEM).orElseThrow();

        assertThat(drain(rowsWhosePermitEndsRightAfterItIsJudged().allRowsForAsker(workflowId, 0)).get(0))
                .containsExactly(NAME, MEMO, MASKED, DEPT);

        assertThat(permitUses(asker)).singleElement()
                .satisfies(l -> assertThat(l.getTarget()).isEqualTo(ApprovalAuditTrail.requestTarget(permit)));
    }

    @Test
    void aDownloadTheInquiryPurposeGateRefusesLeavesNoPermitUseLine() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);
        Nl2sqlRowsFileService refused = new Nl2sqlRowsFileService(rows(), new InquiryPurposeGate() {
            @Override
            public Long admit(String userId, RequestAttributes attributes) {
                return null;
            }

            @Override
            public void admitOutput(String userId, RequestAttributes attributes, String workflowId, int resultIndex,
                                    String fileFormat) {
                throw new BusinessException(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED);
            }
        });

        assertThatThrownBy(() -> refused.fileForAsker(workflowId, 0, Nl2sqlRowsFileService.CSV))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> refused.fileForAskerAsViewer(workflowId, 0, Nl2sqlRowsFileService.XLSX))
                .isInstanceOf(BusinessException.class);
        assertThat(permitUses(asker)).as("보내지 않은 파일은 Permit 를 쓴 것이 아니다").isEmpty();

        new Nl2sqlRowsFileService(rows()).fileForAsker(workflowId, 0, Nl2sqlRowsFileService.CSV);
        assertThat(permitUses(asker)).as("관문을 지난 내려받기는 남는다").hasSize(1);
    }

    // 판정 바로 뒤에 하루가 지난다 — 창 밖 다시 읽기처럼 행을 읽는 동안 시계가 Permit 의 끝을 넘는 자리.
    private Nl2sqlResultRowsService rowsWhosePermitEndsRightAfterItIsJudged() {
        PermitService permits = new PermitService(requests, audit, clock) {
            @Override
            public Optional<Long> maskingReleasePermit(String userId, String workflowId, int itemIndex) {
                Optional<Long> permit = super.maskingReleasePermit(userId, workflowId, itemIndex);
                clock.advance(Duration.ofDays(1));
                return permit;
            }
        };
        return new Nl2sqlResultRowsService(storage, universeService, mock(DbBrowseService.class), permits);
    }

    @Test
    void aPersonWithoutAPermitReadsAsTheirRoleDoes() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        actAs(asker);

        Nl2sqlResultPageDto page = rows().pageForAsker(workflowId, 0, 0, 10);

        assertThat(page.getRows().get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        assertThat(permitUses(asker)).as("쓰지 않은 읽기는 남기지 않는다").isEmpty();
    }

    @Test
    void anEndedPermitChangesNothing() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 2);
        actAs(asker);
        assertThat(rows().pageForAsker(workflowId, 0, 0, 10).getRows().get(0)).containsExactly(NAME, MEMO, MASKED, DEPT);

        clock.advance(Duration.ofDays(2));

        assertThat(rows().pageForAsker(workflowId, 0, 0, 10).getRows().get(0))
                .containsExactly(MASKED, MASKED, MASKED, DEPT);
    }

    @Test
    void anotherPersonsPermitDoesNotMoveTheMaskingOfSomeoneWhoDidNotAskTheTurn() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        // 다른 사람이 같은 결과에 Permit 를 쥐어도(결과를 가리키는 판정은 신청 쪽의 일이다) 그 사람은 질문한 사람이 아니다.
        String operator = person(universeId, QuviRole.UNIVERSE_ADMIN);
        grantPermit(universeId, operator, workflowId, 5);
        actAs(operator, QuviRole.UNIVERSE_ADMIN);

        Nl2sqlResultPageDto page = rows().pageForAsker(workflowId, 0, 0, 10);

        assertThat(page.getRows().get(0))
                .as("운영자의 기본 판정 — Hide from everyone·Hide on screens 는 가리고 Hide from users 는 보인다")
                .containsExactly(NAME, MASKED, MASKED, DEPT);
        assertThat(permitUses(operator)).isEmpty();
    }

    @Test
    void theAskersPermitIsNotAnotherPersonsEvenWhenTheOtherReadsTheSameResult() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        String operator = person(universeId, QuviRole.UNIVERSE_ADMIN);
        actAs(operator, QuviRole.UNIVERSE_ADMIN);

        assertThat(rows().pageForAsker(workflowId, 0, 0, 10).getRows().get(0))
                .containsExactly(NAME, MASKED, MASKED, DEPT);
        assertThat(drain(rows().allRowsForAsker(workflowId, 0)).get(0)).containsExactly(NAME, MASKED, MASKED, DEPT);
    }

    @Test
    void theDownloadFollowsThePageForTheAskerAndKeepsHideFromEveryoneMasked() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        grantPermit(universeId, asker, workflowId, 5);
        actAs(asker);

        assertThat(drain(rows().allRowsForAsker(workflowId, 0)).get(0)).containsExactly(NAME, MEMO, MASKED, DEPT);
        assertThat(drain(rows().allRowsForAskerAsViewer(workflowId, 0, () -> { })).get(0))
                .as("결과 파일 링크를 질문한 사람이 자기 화면에서 열면 그 사람 자신의 열람이다")
                .containsExactly(NAME, MEMO, MASKED, DEPT);
        assertThat(permitUses(asker)).hasSize(2);
    }

    @Test
    void theDownloadWithoutAPermitOrAfterItsEndIsMasked() {
        Long universeId = universe();
        String asker = person(universeId);
        String workflowId = turnAskedBy(universeId, asker);
        actAs(asker);
        assertThat(drain(rows().allRowsForAsker(workflowId, 0)).get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);

        grantPermit(universeId, asker, workflowId, 1);
        clock.advance(Duration.ofDays(1));

        assertThat(drain(rows().allRowsForAsker(workflowId, 0)).get(0)).containsExactly(MASKED, MASKED, MASKED, DEPT);
        assertThat(permitUses(asker)).isEmpty();
    }

    @Test
    void aResultWhoseTableHidesNothingBeyondHideFromEveryoneCannotBeRequested() {
        Long universeId = universe();
        String asker = person(universeId);
        String onlyEveryone = turnWithOnlyHideFromEveryone(universeId, asker);
        String mixed = turnAskedBy(universeId, asker);
        actAs(asker);

        assertThat(targets.refusal(asker, onlyEveryone, 0)).contains(ApprovalRefusal.NOTHING_MASKED);
        assertThat(targets.refusal(asker, mixed, 0)).isEmpty();
    }

    @Test
    void anOperatorHasSomethingToReleaseWhereHideOnScreensMasksTheirTable() {
        Long universeId = universe();
        String operator = person(universeId, QuviRole.UNIVERSE_ADMIN);
        String mixed = turnAskedBy(universeId, operator);
        actAs(operator, QuviRole.UNIVERSE_ADMIN);

        assertThat(targets.refusal(operator, mixed, 0))
                .as("운영자 판정은 Hide on screens 컬럼(memo)도 가리므로 풀 것이 있다")
                .isEmpty();
    }
}
