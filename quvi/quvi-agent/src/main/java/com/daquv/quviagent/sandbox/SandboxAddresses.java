package com.daquv.quviagent.sandbox;

import java.io.IOException;
import java.util.Optional;

/**
 * 살아 있는 샌드박스 컨테이너를 주소로 찾아 그 대화 id 를 답한다 — 서비스 간 주소 조회({@code GET /internal/sandboxes?address=})만
 * 쓴다. 컨테이너는 이 배포의 docker 가 가진 것만 본다.
 */
public interface SandboxAddresses {

    /**
     * @param address 컨테이너의 IP(IPv4 점 표기 또는 IPv6)
     * @return 그 주소를 가진 도는 컨테이너의 대화 id. 없거나, 같은 주소를 가진 컨테이너가 둘 이상이어서 하나를 고를 수 없으면 비어 있다
     * @throws SandboxUnavailableException docker 가 답하지 않는다
     */
    Optional<String> conversationAt(String address) throws IOException;

    /** 주소로 쓸 수 있는 글인가 — IPv4 점 표기이거나 IPv6 글자뿐인 것. 이름은 아니다. */
    static boolean isAddress(String text) {
        return DockerSandboxAddresses.normalized(text) != null;
    }
}
