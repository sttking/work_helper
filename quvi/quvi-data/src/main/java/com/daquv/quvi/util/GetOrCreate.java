package com.daquv.quvi.util;

import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;

/**
 * UNIQUE 제약으로 보호되는 get-or-create 의 동시성 안전 헬퍼.
 *
 * <p>다중 인스턴스(이중화) 배포에서 {@code find().orElseGet(save())} 는 TOCTOU 다 — 두
 * 프로세스가 같은 키를 동시에 INSERT 하면 중복 행이 생긴다. 근본
 * 가드는 대상 컬럼의 DB UNIQUE 제약이고, 이 헬퍼는 제약을 어긴 loser 의
 * {@link DataIntegrityViolationException} 을 흡수해 winner 가 만든 행을 재조회로 돌려준다.</p>
 *
 * <p>전제: {@code create} 는 flush 를 강제(예: {@code saveAndFlush})해 위반을 즉시 표면화해야
 * 한다. winner 가 아직 commit 하지 않아 재조회가 비는 극히 드문 동시-commit 케이스에서는 원
 * 예외를 그대로 던진다 — 어떤 경우에도 중복 행은 생기지 않으며(UNIQUE 가 강제), 호출자는
 * 다음 요청에서 자연히 winner 행을 보게 된다.</p>
 *
 * <p><b>커밋 경계 조건 — 이걸 어기면 흡수가 성립하지 않는다.</b> {@code create} 는 <b>자기
 * 트랜잭션에서 커밋</b>돼야 한다. 상위 트랜잭션 안에서 flush 가 UNIQUE 를 위반하면 JPA 가 그
 * 트랜잭션을 rollback-only 로 마킹하므로, 아래 재조회가 성공해 값을 돌려줘도 <b>상위 커밋이
 * {@code UnexpectedRollbackException} 으로 깨진다</b> — 호출자는 여전히 죽고 실패의 종류만
 * 바뀐다. 따라서 (a) 트랜잭션 밖, (b) {@code REQUIRES_NEW} 로 분리된 create, (c) 재시도 지점이
 * 트랜잭션 경계 자체인 경우에만 쓴다. 단일 대형 트랜잭션 안의 find-or-create 에는 쓰지 말 것
 *. (c) 의 예는 {@code OriginService.upsertOriginTx} — 경계가 작고 명시적이라
 * 그 자리에서 재시도가 성립한다.</p>
 */
public final class GetOrCreate {

    private GetOrCreate() {
    }

    public static <T> T getOrCreate(Supplier<Optional<T>> find, Supplier<T> create) {
        Optional<T> existing = find.get();
        if (existing.isPresent()) {
            return existing.get();
        }
        try {
            return create.get();
        } catch (DataIntegrityViolationException e) {
            return find.get().orElseThrow(() -> e);
        }
    }
}
