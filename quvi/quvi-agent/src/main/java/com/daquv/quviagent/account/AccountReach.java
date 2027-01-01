package com.daquv.quviagent.account;

import java.util.List;
import java.util.Map;

/**
 * 계정이 Group 을 거쳐 닿는 것 — Universe 와 지닌 Request Attribute. Group 기능이 채우고, {@link Accounts} 가 토큰을 찍을 계정의 모양에
 * 싣는다.
 *
 * <p>계약: 계정이 쓸 수 있는지는 보지 않는다 — {@link Accounts} 가 이미 본 계정만 묻는다.
 */
public interface AccountReach {

    /** 작은 id 부터. */
    List<Long> universesOf(String userId);

    /** 토큰의 최상위 클레임으로 실을 이름 → 글 또는 글의 목록. */
    Map<String, Object> attributesOf(String userId);
}
