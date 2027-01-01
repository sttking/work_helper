package com.daquv.quviagent.apps;

import java.util.List;

/**
 * 마켓에서 고른 앱 — 고른 사람의 앱 칸에만, 그 사람의 별칭으로 선다. 조직 앱의 문이 마켓을 이것으로만 본다.
 */
public interface PickedApps {

    /** 그 사람이 고른 앱 하나 — 주소의 낱말(별칭)과 지금 실리는 revision 의 번들. */
    record Picked(String alias, String bundleHash) {
    }

    /** 고른 순서. 내려간 앱의 것은 없다. */
    List<Picked> of(String userId);

    /** 마켓의 앱 이름이나 누군가의 별칭이 이 주소를 쥐고 있는가 — 대소문자를 가리지 않는다. */
    boolean claims(String id);

    /** 그 사람이 이 주소의 앱을 열었다 — 고른 앱이 아니면 아무것도 하지 않는다. */
    void opened(String userId, String id);
}
