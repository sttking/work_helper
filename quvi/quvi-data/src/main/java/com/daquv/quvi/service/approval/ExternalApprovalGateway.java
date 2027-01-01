package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.ApprovalRequest;

import java.util.Optional;

/** 배포가 가리킨 바깥 승인 시스템으로 가는 문. 한 배포에 하나이고 그 주소는 Universe 가 아니라 배포의 것이다. */
public interface ExternalApprovalGateway {

    /** 이 배포가 바깥 승인 방식을 쓰도록 설정됐는가 — 아니면 Approval Rule 이 EXTERNAL 을 고를 수 없다. */
    boolean available();

    /** 바깥 시스템에 결정을 물을 주소가 설정됐는가 — 아니면 바깥 결정은 되부름으로만 온다. */
    default boolean polls() {
        return false;
    }

    /**
     * 신청을 바깥으로 보낸다. 신청을 저장한 transaction 이 끝난 뒤에 부른다.
     *
     * @return 바깥 시스템이 그 신청에 붙인 참조, 보냈지만 붙이지 않았으면 empty
     * @throws ExternalApprovalException 보내지 못했다 — 신청은 PENDING 으로 남아 다시 보내거나 기다림 한도에서 끝난다
     */
    Optional<String> forward(ApprovalRequest request, String reason, String requesterNm);

    /** 바깥 시스템에 그 신청의 결정을 묻는다. 계약: 침묵·오류는 예외가 아니라 {@link ExternalDecision#none()} 이다. */
    ExternalDecision poll(ApprovalRequest request);
}
