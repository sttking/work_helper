package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.service.sql.access.RequestAttributes;

/** 사람이 묻는 질문의 입구 — 조회 목적을 받는 Universe 에서 목적이 실려 왔는지 본다. */
@FunctionalInterface
public interface InquiryPurposeGate {

    /** 목적을 받지 않는 Universe 면 아무것도 보지 않는다. */
    InquiryPurposeGate OPEN = (userId, attributes) -> null;

    /** 이 사람이 선 Universe 의 설정 — 목적을 받지 않으면 꺼진 설정이다. */
    default InquiryPurposePolicy policyForUser(String userId) {
        return InquiryPurposePolicy.off();
    }

    /**
     * {@link #admit} 이 돌려주는, 목적 없이 받았다는 표지 — 나중에 선언하는 Universe 에서 목적이 실려 오지 않은 조회다. 고른 기록의
     * id 가 아니다: 받은 쪽은 그 조회에 이 표지를 적고 고른 기록을 가리키지 않는다.
     */
    long UNDECLARED = -1L;

    /**
     * 실려 온 목적이 이 Universe 의 목록에 맞으면 그 고른 기록의 id, 목적을 받지 않는 Universe 면 {@code null}, 나중에 선언하는
     * Universe 에서 목적이 없으면 {@link #UNDECLARED}. 조회마다 받는 Universe 에서 목적이 없거나 맞지 않으면
     * {@code INQUIRY_PURPOSE_REQUIRED} 로 던진다.
     */
    Long admit(String userId, RequestAttributes attributes);

    /**
     * 데이터 표면의 ExecuteSql 입구 — {@link #admit} 와 같이 판정한다. {@code recorded} 면 받은 호출 하나를 조회 한 줄로 남긴다: 밖의
     * agent 의 호출이다. quvi-data 자신의 Orchestrator 가 사람의 turn 안에서 부른 호출은 그 turn 이 이미 받은 조회라 판정만 하고 줄은
     * 남기지 않는다. 계약: 실행 전에, 받은 호출마다 한 번 부른다.
     */
    default Long admitExecuteSql(String userId, RequestAttributes attributes, boolean recorded) {
        return admit(userId, attributes);
    }

    /**
     * quvi-data 자신의 Orchestrator 가 사람의 turn 안에서 맡긴 질문의 입구 — {@link #admit} 와 같이 판정하되 고른 기록을 새로 쓰지 않고,
     * 맡긴 turn({@code delegatingWorkflowId}, 검증 전·null 허용)이 같은 사람의 turn 이면 그 turn 이 가리키는 고른 기록의 id 를
     * 돌려준다. 그 turn 이 이미 받은 조회다. 가리킬 것이 없으면 {@code null}.
     */
    default Long admitDelegated(String userId, RequestAttributes attributes, String delegatingWorkflowId) {
        return admit(userId, attributes);
    }

    /**
     * 결과 파일 입구 — Universe 가 산출물도 조회로 세면 {@link #admit} 와 같이 판정해 거절하거나, 받은 내려받기 하나를 조회 한 줄로
     * 남긴다. 세지 않는 Universe 면 아무것도 하지 않는다. 계약: 파일 스트림을 열기 전에 부른다.
     */
    default void admitOutput(String userId, RequestAttributes attributes, String workflowId, int resultIndex,
                             String fileFormat) {
    }
}
