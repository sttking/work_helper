package com.daquv.quviagent.remotedir;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.pccall.PcCallTargets;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 고객사 도메인의 호출에 앱이 읽을 그 도메인의 지금 대상 — 도메인 설정 그대로의 {@code {host, dir, jumpHost}} 와 인증이다. 앱은 이것을 자기가 고정한
 * 값과 맞대 보고, 다르면 따라가지 않고 거절한다. 사내 박스의 주소는 그 사람의 reach 행이 앱에 주는 것이라 여기서 싣지 않는다.
 */
@Component
class CustomerDomainTargets implements PcCallTargets {

    private static final int SSH_PORT = 22;

    private final CustomerDomainStore domains;

    CustomerDomainTargets(CustomerDomainStore domains) {
        this.domains = domains;
    }

    @Override
    public Target of(String server, String domain) {
        if (!RemoteCalls.SHIP.equals(server)) {
            return null;
        }
        return domains.find(domain).map(d -> {
            ObjectNode t = JsonMappers.DEFAULT.createObjectNode()
                    .put("host", stated(d, d.target()))
                    .put("dir", d.targetDir());
            if (d.jump() == null) {
                t.putNull("jumpHost");
            } else {
                t.put("jumpHost", stated(d, d.jump()));
            }
            return new Target(t, d.auth());
        }).orElse(null);
    }

    private static String stated(CustomerDomainStore.CustomerDomain d, CustomerDomainStore.Endpoint e) {
        return e.port() == SSH_PORT ? d.statedHost(e) : d.statedHost(e) + ":" + e.port();
    }
}
