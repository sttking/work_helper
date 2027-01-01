package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/**
 * property — the Users list reads every person's roles, Custom Roles and second factor with no IN list longer than
 * Oracle's 1000, and still gets every row back in the order of the people asked.
 */
class PeopleInChunksTest {

    @Test
    void aListOfMoreThanAThousandPeopleIsReadInInListsOracleAccepts() {
        List<String> ids = IntStream.range(0, 1201).mapToObj(i -> "user" + i).toList();
        List<Integer> asked = new ArrayList<>();

        List<String> got = People.inChunks(ids, chunk -> {
            asked.add(chunk.size());
            return chunk.stream().map(id -> id + ":row").toList();
        });

        assertThat(asked).allMatch(n -> n <= 1000).hasSize(3);
        assertThat(got).hasSize(1201).startsWith("user0:row").endsWith("user1200:row");
    }

    @Test
    void noPeopleAskNothing() {
        List<Integer> asked = new ArrayList<>();
        assertThat(People.inChunks(List.of(), chunk -> {
            asked.add(chunk.size());
            return List.of();
        })).isEmpty();
        assertThat(asked).isEmpty();
    }
}
