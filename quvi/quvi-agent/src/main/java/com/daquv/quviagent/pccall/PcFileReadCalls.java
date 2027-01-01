package com.daquv.quviagent.pccall;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.relay.PcFileReads;

/**
 * PC 파일을 읽은 대화는 PC 호출의 기록에서 안다 — 호출은 대화를 지울 때에만 지워져({@link PcCalls#forgetSession}) 따로 적어 둘 표시가 없다.
 * 일을 맡긴 대화가 읽었으면 맡은 대화도 읽은 것이다.
 */
@Component
class PcFileReadCalls implements PcFileReads {

    // 명령의 출력에는 PC 파일의 내용이 들 수 있고 들었는지는 알 수 없다 — 돈 명령은 모두 읽은 것으로 센다.
    private static final List<String> READS = List.of(PcCalls.PC_FILE_READ, PcCalls.PC_SHELL_RUN, PcCalls.PC_SHELL_FETCH);

    private final QuringPcCallRepository calls;

    PcFileReadCalls(QuringPcCallRepository calls) {
        this.calls = calls;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasRead(String sessionId) {
        Set<String> line = new LinkedHashSet<>();
        for (String at = sessionId; at != null && line.add(at); at = calls.handedBy(at).orElse(null)) {
        }
        return !line.isEmpty() && READS.stream().anyMatch(kind -> calls.countRun(line, kind) > 0);
    }
}
