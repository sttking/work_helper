package com.daquv.quvi.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Purpose: property — get-or-create 의 동시성 흡수 계약.
 * UNIQUE 제약이 막은 loser 의 DataIntegrityViolationException 을 winner 재조회로 흡수하고,
 * winner 가 아직 안 보이는 동시-commit 케이스에서만 원 예외를 전파한다 — 어떤 경우에도 create 는
 * 1회만 시도(중복 행 미생성)됨을 input→output 레벨로 잠근다.
 */
class GetOrCreateTest {

    @Test
    @DisplayName("이미 존재하면 create 를 호출하지 않고 기존 값을 반환한다")
    void returnsExistingWithoutCreating() {
        AtomicInteger creates = new AtomicInteger();

        String result = GetOrCreate.getOrCreate(
                () -> Optional.of("existing"),
                () -> { creates.incrementAndGet(); return "created"; });

        assertThat(result).isEqualTo("existing");
        assertThat(creates.get()).isZero();
    }

    @Test
    @DisplayName("없으면 create 로 생성해 반환한다")
    void createsWhenAbsent() {
        String result = GetOrCreate.getOrCreate(
                () -> Optional.empty(),
                () -> "created");

        assertThat(result).isEqualTo("created");
    }

    @Test
    @DisplayName("create 가 UNIQUE 위반이면 winner 행을 재조회해 반환한다 (loser 흡수)")
    void absorbsUniqueViolationByRefetchingWinner() {
        AtomicInteger finds = new AtomicInteger();
        // 1st find: 비어 있음(우리도 생성 시도) → create 가 동시 winner 때문에 위반 → 2nd find: winner 보임
        Supplier<Optional<String>> find = () ->
                finds.getAndIncrement() == 0 ? Optional.empty() : Optional.of("winner");

        String result = GetOrCreate.getOrCreate(
                find,
                () -> { throw new DataIntegrityViolationException("uq violation"); });

        assertThat(result).isEqualTo("winner");
        assertThat(finds.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("위반이지만 winner 가 아직 안 보이면(동시 commit) 원 예외를 전파한다 — 중복 행은 절대 안 생김")
    void rethrowsWhenWinnerNotYetVisible() {
        DataIntegrityViolationException boom = new DataIntegrityViolationException("uq violation");

        assertThatThrownBy(() -> GetOrCreate.getOrCreate(
                () -> Optional.empty(),
                () -> { throw boom; }))
                .isSameAs(boom);
    }
}
