package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeChoiceDto;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption.Reason;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeTiming;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 조회 목적을 받는 Universe 에서 사람이 묻는 질문은 그 Universe 목록의 목적이 실려 와야만 선다. 목적이 없거나,
 *          목록에 없거나, 사유가 필요한 목적에 사유가 없으면 거절이다. 받지 않는 Universe 는 아무것도 보지 않는다. 선 질문은 같은 날
 *          같은 사람이 같은 목적·사유로 고른 기록 아래에 서고, 없으면 새 기록이 생긴다. 이름 비교는 표기를 가리지 않는다.
 *
 *          시점·산출물 설정은 비워 두면 로그인 때 한 번·세지 않음이고, 저장한 값은 그대로 읽히며, 모르는 저장값은 기본으로 읽힌다.
 *
 * Rule: IP-I1
 * Rule: IP-I3
 * Rule: IP-I5
 * Rule: IP-I7
 */
class InquiryPurposeGateTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 987_660_001L;
    private static final long OTHER = 987_660_002L;
    private static final String PERSON = "iqp-person";
    private static final String ELSEWHERE = "iqp-elsewhere";

    @Autowired private InquiryPurposeService service;
    @Autowired private UserRepository userRepository;
    @Autowired private UniverseConfigRepository universeConfigRepository;

    @BeforeEach
    void seat() {
        userRepository.save(userIn(PERSON, UNIVERSE));
        userRepository.save(userIn(ELSEWHERE, OTHER));
        service.writePolicy(UNIVERSE, new InquiryPurposePolicy(true, false, "deptPurpose", List.of(
                new InquiryPurposeOption("ANALYSIS", "업무 분석", Reason.OPTIONAL),
                new InquiryPurposeOption("MARKETING", "마케팅", Reason.REQUIRED))));
    }

    @Test
    void aUniverseThatTakesNoPurposeLooksAtNothing() {
        assertThat(service.admit(ELSEWHERE, RequestAttributes.empty())).isNull();
    }

    @Test
    void aQuestionWithoutAPurposeIsRefused() {
        assertRequired(() -> service.admit(PERSON, RequestAttributes.empty()));
        assertRequired(() -> service.admit(PERSON, RequestAttributes.of(Map.of("otherName", "ANALYSIS"))));
    }

    @Test
    void aPurposeOutsideTheListIsRefused() {
        assertRequired(() -> service.admit(PERSON, RequestAttributes.of(Map.of("deptPurpose", "HR"))));
        assertRequired(() -> service.admit(PERSON, RequestAttributes.of(Map.of("deptPurpose", List.of("ANALYSIS", "MARKETING")))));
    }

    @Test
    void aPurposeThatNeedsAReasonIsRefusedWithoutOne() {
        assertRequired(() -> service.admit(PERSON, RequestAttributes.of(Map.of("deptPurpose", "MARKETING"))));
        assertRequired(() -> service.admit(PERSON,
                RequestAttributes.of(Map.of("deptPurpose", "MARKETING", "deptPurposeReason", "  "))));
    }

    @Test
    void questionsStandUnderTheChoiceMadeOnScreen() {
        InquiryPurposeChoiceDto chosen = service.choose(PERSON, "MARKETING", "12월 캠페인 대상");

        Long first = service.admit(PERSON,
                RequestAttributes.of(Map.of("dept_purpose", "MARKETING", "DeptPurposeReason", "12월 캠페인 대상")));
        Long second = service.admit(PERSON,
                RequestAttributes.of(Map.of("deptPurpose", "MARKETING", "deptPurposeReason", "12월 캠페인 대상")));

        assertThat(chosen.attributeName()).isEqualTo("deptPurpose");
        assertThat(chosen.reasonAttributeName()).isEqualTo("deptPurposeReason");
        assertThat(first).isEqualTo(chosen.id());
        assertThat(second).isEqualTo(chosen.id());
    }

    // quring 은 화면에서 고른(그리고 quvi 가 확인한) 목적을 그 사람의 token 클레임으로 싣고, 데이터 표면은 그 클레임을 Request
    // Attribute 줄로 옮긴다 — 그 줄로 온 목적이 질문 입구를 지나 고른 기록 아래에 선다.
    @Test
    void aPurposeCarriedOnTheQuringTokenStandsUnderTheChoiceMadeOnScreen() {
        InquiryPurposeChoiceDto chosen = service.choose(PERSON, "MARKETING", "12월 캠페인 대상");
        String wire = RequestAttributeWire.encode(Map.of(chosen.attributeName(), chosen.code(),
                chosen.reasonAttributeName(), chosen.reason()));

        Long admitted = service.admit(PERSON, RequestAttributes.of(RequestAttributeWire.decodeRaw(wire)));

        assertThat(admitted).isEqualTo(chosen.id());
    }

    @Test
    void aCarriedPurposeWithNoChoiceStartsOneRecord() {
        Long first = service.admit(PERSON, RequestAttributes.of(Map.of("deptPurpose", "ANALYSIS")));
        Long second = service.admit(PERSON, RequestAttributes.of(Map.of("deptPurpose", "ANALYSIS")));
        Long withReason = service.admit(PERSON,
                RequestAttributes.of(Map.of("deptPurpose", "ANALYSIS", "deptPurposeReason", "월말 보고")));

        assertThat(first).isNotNull().isEqualTo(second);
        assertThat(withReason).isNotNull().isNotEqualTo(first);
    }

    @Test
    void choosingIsRefusedOutsideTheList() {
        assertThatThrownBy(() -> service.choose(PERSON, "HR", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.choose(ELSEWHERE, "ANALYSIS", null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void turningOnWithAnEmptyListIsRefused() {
        assertThatThrownBy(() -> service.writePolicy(OTHER, new InquiryPurposePolicy(true, false, null, List.of())))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void timingAndOutputsDefaultToLoginAndNotCountedAndReadBackWhatWasSaved() throws Exception {
        assertThat(service.policyOf(UNIVERSE).timing()).isEqualTo(InquiryPurposeTiming.AT_LOGIN);
        assertThat(service.policyOf(UNIVERSE).countOutputs()).isFalse();
        assertThat(service.policyOf(OTHER).timing()).isEqualTo(InquiryPurposeTiming.AT_LOGIN);

        List<InquiryPurposeOption> options = service.policyOf(UNIVERSE).options();
        service.writePolicy(UNIVERSE, new InquiryPurposePolicy(true, true, "deptPurpose", options,
                InquiryPurposeTiming.AFTER_THE_FACT, true));
        assertThat(service.policyOf(UNIVERSE).timing()).isEqualTo(InquiryPurposeTiming.AFTER_THE_FACT);
        assertThat(service.policyOf(UNIVERSE).countOutputs()).isTrue();

        service.writePolicy(UNIVERSE, new InquiryPurposePolicy(true, true, "deptPurpose", options));
        assertThat(universeConfigRepository.findById(UNIVERSE).orElseThrow().getInquiryPurposeTiming()).isNull();
        assertThat(universeConfigRepository.findById(UNIVERSE).orElseThrow().getInquiryPurposeCountOutputs()).isNull();

        universeConfigRepository.editRow(UNIVERSE, row -> row.setInquiryPurposeTiming("RETIRED_VALUE"));
        assertThat(service.policyOf(UNIVERSE).timing()).isEqualTo(InquiryPurposeTiming.AT_LOGIN);
    }

    @Test
    void theSettingsJsonCarriesTimingAndCountOutputsAndReadsAnOldBodyAsTheDefaults() throws Exception {
        InquiryPurposePolicy old = JsonMappers.DEFAULT.readValue(
                "{\"enabled\":true,\"allowChange\":true,\"attributeName\":null,\"options\":[]}",
                InquiryPurposePolicy.class);
        InquiryPurposePolicy timed = JsonMappers.DEFAULT.readValue(
                "{\"enabled\":true,\"options\":[],\"timing\":\"AT_EACH_INQUIRY\",\"countOutputs\":true}",
                InquiryPurposePolicy.class);

        assertThat(old.timing()).isEqualTo(InquiryPurposeTiming.AT_LOGIN);
        assertThat(old.countOutputs()).isFalse();
        assertThat(timed.timing()).isEqualTo(InquiryPurposeTiming.AT_EACH_INQUIRY);
        assertThat(timed.countOutputs()).isTrue();
        assertThat(JsonMappers.DEFAULT.readTree(JsonMappers.DEFAULT.writeValueAsString(timed)).fieldNames())
                .toIterable().contains("timing", "countOutputs");
    }

    private static void assertRequired(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED));
    }

    private static User userIn(String userId, Long universeId) {
        User user = User.builder().userId(userId).userPwd("").userNm(userId).build();
        user.assignUniverse(universeId);
        return user;
    }
}
