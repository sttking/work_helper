package com.daquv.quvi.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a transport is only a way to connect: it answers every DB operation, and an operation it
 * cannot do says why. Only what the SDK genuinely cannot do (switching session identity) is unavailable to BigQuery.
 *
 * Rule: DB-A3
 */
class TransportSupportTest {

    @Test
    @DisplayName("모든 transport 가 모든 연산에 답하고, 불가에는 화면에 실을 이유가 있다")
    void every_transport_answers_every_operation_with_a_reason_when_unavailable() {
        List<String> missing = new ArrayList<>();
        for (DbTransport transport : DbTransport.values()) {
            for (DbTransport.Operation op : DbTransport.Operation.values()) {
                DbTransport.Support support = transport.support(op);
                if (support == null || (!support.available()
                        && (support.reason() == null || support.reason().isBlank()))) {
                    missing.add(transport + "." + op);
                }
            }
        }
        assertThat(missing).isEmpty();
    }

    @Test
    @DisplayName("BigQuery 는 session 신원 전환과 쓰기 트랜잭션만 빠진다")
    void bigquery_lacks_only_what_its_sdk_cannot_do() {
        Set<DbTransport.Operation> unavailable = EnumSet.noneOf(DbTransport.Operation.class);
        for (DbTransport.Operation op : DbTransport.Operation.values()) {
            if (!DbTransport.BIGQUERY.supports(op)) {
                unavailable.add(op);
            }
        }
        assertThat(unavailable).containsExactlyInAnyOrder(DbTransport.Operation.SESSION_SUBJECT_SWITCH,
                DbTransport.Operation.WRITE_TRANSACTION);
    }
}
