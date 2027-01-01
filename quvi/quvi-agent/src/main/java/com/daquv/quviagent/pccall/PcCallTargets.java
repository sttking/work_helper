package com.daquv.quviagent.pccall;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 고객사 도메인에 도는 quring 자신의 호출에 앱이 읽을 그 도메인의 지금 대상과 인증 — 앱은 대상을 자기 고정값과 맞대 보고 다르면 거절한다. 그런 도메인이
 * 아니면(사내 박스, 지워진 도메인) null.
 */
public interface PcCallTargets {

    /** @param target {@code {host, dir, jumpHost}}; {@code auth} 는 {@code key} 또는 {@code password} */
    record Target(JsonNode target, String auth) {
    }

    Target of(String server, String domain);

    PcCallTargets NONE = (server, domain) -> null;
}
