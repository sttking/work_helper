package com.daquv.quviagent.remotedir;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 대화의 샌드박스가 원격 호출의 문에 보이는 값 — 그 대화 하나만 이름한 서명값이다(SBX-I14). PC 경유 네트워크의 값과 용도가 달라 서로의 문에서 통하지
 * 않는다. 스스로 끝나지 않고(컨테이너가 사는 동안 싣는다) 그 자체로는 아무것도 주지 않는다: 호출마다 문이 대화의 원격 서버와 문을 다시 본다.
 */
@Component
public class RemoteCallToken {

    static final String PURPOSE = "qrc";

    private final SignedPayloads signed;

    RemoteCallToken(SignedPayloads signed) {
        this.signed = signed;
    }

    public String of(String sessionId) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("s", sessionId);
        return signed.sign(PURPOSE, body, 0);
    }

    /** 값이 이름한 대화 — 우리 것이 아니면 비어 있다. */
    Optional<String> sessionOf(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return signed.verify(PURPOSE, token).map(b -> b.path("s").asText("")).filter(s -> !s.isBlank());
    }
}
