package com.daquv.quviagent.allowance;

import com.daquv.quviagent.support.Hashes;

/**
 * 다시 묻지 않기로 한 것이 미치는 데 — 한 사람의 한 대화에서, 한 서버의 한 시작 디렉토리에서, 적힌 그대로의 명령 하나(RD-I6). 어느 PC 의 것인지는 여기 없고
 * {@link Allowances#standsOn} 이 답한다.
 *
 * @param server 서버의 종류({@code ship}·{@code fleet})
 */
public record Scope(String userId, String sessionId, String server, String host, String dir, String command) {

    // 길이를 앞에 적어, 칸의 경계를 옮긴 다른 여섯 값이 같은 글이 되지 않게 한다.
    String hash() {
        StringBuilder b = new StringBuilder();
        for (String part : new String[] {userId, sessionId, server, host, dir, command}) {
            String p = part == null ? "" : part;
            b.append(p.length()).append(':').append(p);
        }
        return Hashes.sha256Hex(b.toString());
    }
}
