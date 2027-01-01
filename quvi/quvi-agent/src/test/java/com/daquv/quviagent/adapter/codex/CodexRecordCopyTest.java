package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * refactor-safety — a thread's rollout is copied from one Codex home to another at the same place under {@code sessions/}, only
 * the files of that thread, and a name that could leave the directory copies nothing.
 */
class CodexRecordCopyTest {

    @TempDir
    Path root;

    @Test
    void onlyTheThreadsRolloutIsCopiedAndTheSourceStays() throws IOException {
        Path day = root.resolve("a/sessions/2026/12/19");
        Files.createDirectories(day);
        Files.writeString(day.resolve("rollout-2026-12-19T01-02-03-thr-1.jsonl"), "1");
        Files.writeString(day.resolve("rollout-2026-12-19T01-02-04-thr-2.jsonl"), "2");

        assertThat(CodexRecordCopy.copy(root.resolve("a"), root.resolve("b"), "thr-1")).isTrue();

        assertThat(root.resolve("b/sessions/2026/12/19/rollout-2026-12-19T01-02-03-thr-1.jsonl")).hasContent("1");
        assertThat(root.resolve("b/sessions/2026/12/19/rollout-2026-12-19T01-02-04-thr-2.jsonl")).doesNotExist();
        assertThat(day.resolve("rollout-2026-12-19T01-02-03-thr-1.jsonl")).exists();
    }

    @Test
    void anOlderCopyAtTheTargetIsNotLeftWhereTheRolloutCouldNotBeCopied() throws IOException {
        Path older = Files.createDirectories(root.resolve("b/sessions/2026/12/19"));
        Files.writeString(older.resolve("rollout-2026-12-19T01-02-03-thr-1.jsonl"), "older");
        Files.writeString(older.resolve("rollout-2026-12-19T01-02-04-thr-2.jsonl"), "2");
        Files.createDirectories(root.resolve("a"));

        assertThat(CodexRecordCopy.copy(root.resolve("a"), root.resolve("b"), "thr-1")).isFalse();

        assertThat(older.resolve("rollout-2026-12-19T01-02-03-thr-1.jsonl")).doesNotExist();
        assertThat(older.resolve("rollout-2026-12-19T01-02-04-thr-2.jsonl")).exists();
    }

    @Test
    void nothingIsCopiedForAMissingThreadOrAnEscapingName() throws IOException {
        Files.createDirectories(root.resolve("a/sessions"));

        assertThat(CodexRecordCopy.copy(root.resolve("a"), root.resolve("b"), "none")).isFalse();
        assertThat(CodexRecordCopy.copy(root.resolve("a"), root.resolve("b"), "../x")).isFalse();
        assertThat(CodexRecordCopy.copy(root.resolve("a"), root.resolve("b"), null)).isFalse();
    }
}
