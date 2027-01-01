package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlDiffResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * merge 한 요청 안에서 같은 두 version 의 diff 를 한 번만 계산한다. 오너 요건·선택 확장·충돌 검사·적용이 각자
 * {@link SlVersionDiffService#diffVersions} 를 부르는데(직접 merge 는 6회) 그 사이 비교하는 두 version 은 바뀌지 않는다.
 *
 * <p>scope 밖에서는 아무것도 기억하지 않는다 — 요청 사이에 재사용하면 그 사이 main 이 움직여 충돌 판정이 낡는다.
 *
 * <p>함정: scope 안에서 어느 version 의 정의 data 를 바꾸는 자리는 {@link #forget} 을 불러야 한다 — 안 그러면 그 version 을
 * 낀 diff 가 바뀌기 전 값으로 돌아온다. 돌려주는 결과는 여러 호출자가 같은 객체를 받으므로 고치지 않는다.
 */
public final class SlDiffMemo {

    private static final ThreadLocal<Map<List<Long>, SlDiffResult>> CURRENT = new ThreadLocal<>();

    private SlDiffMemo() {
    }

    /** 닫으면 이 scope 를 연 쪽일 때만 기억을 버린다 — 바깥 scope 안에서 다시 열어도 바깥 것을 이어 쓴다. */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    public static Scope open() {
        if (CURRENT.get() != null) {
            return () -> { };
        }
        CURRENT.set(new HashMap<>());
        return CURRENT::remove;
    }

    static SlDiffResult diff(Long fromVersionId, Long toVersionId, Supplier<SlDiffResult> compute) {
        Map<List<Long>, SlDiffResult> memo = CURRENT.get();
        if (memo == null || fromVersionId == null || toVersionId == null) {
            return compute.get();
        }
        List<Long> key = List.of(fromVersionId, toVersionId);
        SlDiffResult cached = memo.get(key);
        if (cached != null) {
            return cached;
        }
        SlDiffResult result = compute.get();
        memo.put(key, result);
        return result;
    }

    static void forget(Long versionId) {
        Map<List<Long>, SlDiffResult> memo = CURRENT.get();
        if (memo != null) {
            memo.keySet().removeIf(key -> key.contains(versionId));
        }
    }
}
