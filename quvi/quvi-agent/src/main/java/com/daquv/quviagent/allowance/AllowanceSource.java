package com.daquv.quviagent.allowance;

import java.time.Instant;
import java.util.List;

/**
 * 한 경계의 Allowance 를 한 목록에 내놓는 기능(BND-C3). 경계마다 하나이고, 허용을 만드는 것은 그 경계의 일이다 — 이 문은 읽고 끝낼 뿐이다.
 */
public interface AllowanceSource {

    /**
     * 서 있는 허용 하나.
     *
     * @param id    그 경계 안의 id
     * @param where 무엇에 대한 것인가 — 서버의 이름이나 PC 의 이름. 폴더의 이름과 경로는 싣지 않는다(BND-I7)
     * @param pc    한 PC 에서만 서는 것이면 그 PC 의 이름, 아니면 null
     * @param what  무엇을 돌게 하는가. 그 사람 자신이 읽을 때만 싣고, 관리자가 읽으면 null
     * @param since 언제부터인가 — 모르면 null
     */
    record Allowance(String id, String where, String pc, String what, Instant since) {
    }

    /** 목록의 id 앞에 붙는 낱말 — 경계마다 다르다. */
    String kind();

    /** @param own 그 사람 자신이 읽는가 */
    List<Allowance> of(String person, boolean own);

    /**
     * 그 허용을 끝낸다. 누가 끝냈는지 Audit Log 에 한 줄로 남기는 것도 그 경계의 일이다.
     *
     * @param actor 거둔 사람 — 그 사람 자신이거나 사람을 관리하는 사람
     * @return 서 있던 것이 있었는가
     */
    boolean withdraw(String actor, String person, String id);
}
