package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * refactor-safety — a conversation's Claude record (its transcript and its sub-agents' directory) is copied from one
 * account's directory to another's at the same place, and a name that could leave the directory copies nothing.
 */
class ClaudeRecordCopyTest {

    @TempDir
    Path root;

    @Test
    void theTranscriptAndItsSubAgentDirectoryAreCopiedAndTheSourceStays() throws IOException {
        Path from = root.resolve("a");
        Path cwd = from.resolve("projects/-work");
        Files.createDirectories(cwd.resolve("rec/subagents"));
        Files.writeString(cwd.resolve("rec.jsonl"), "t");
        Files.writeString(cwd.resolve("rec/subagents/agent-1.jsonl"), "s");
        Files.writeString(cwd.resolve("other.jsonl"), "o");

        assertThat(ClaudeRecordCopy.copy(from, root.resolve("b"), "rec")).isTrue();

        assertThat(Files.readString(root.resolve("b/projects/-work/rec.jsonl"))).isEqualTo("t");
        assertThat(Files.readString(root.resolve("b/projects/-work/rec/subagents/agent-1.jsonl"))).isEqualTo("s");
        assertThat(root.resolve("b/projects/-work/other.jsonl")).doesNotExist();
        assertThat(cwd.resolve("rec.jsonl")).exists();
    }

    @Test
    void anOlderCopyAtTheTargetIsNotLeftWhereTheRecordCouldNotBeCopied() throws IOException {
        Path older = Files.createDirectories(root.resolve("b/projects/-work"));
        Files.writeString(older.resolve("rec.jsonl"), "older");
        Files.writeString(older.resolve("other.jsonl"), "o");
        Files.createDirectories(root.resolve("a"));

        assertThat(ClaudeRecordCopy.copy(root.resolve("a"), root.resolve("b"), "rec")).isFalse();

        assertThat(older.resolve("rec.jsonl")).doesNotExist();
        assertThat(older.resolve("other.jsonl")).exists();
    }

    @Test
    void nothingIsCopiedForAMissingRecordOrAnEscapingName() throws IOException {
        Files.createDirectories(root.resolve("a/projects/-work"));
        Files.writeString(root.resolve("a/secret.jsonl"), "x");

        assertThat(ClaudeRecordCopy.copy(root.resolve("a"), root.resolve("b"), "missing")).isFalse();
        assertThat(ClaudeRecordCopy.copy(root.resolve("a"), root.resolve("b"), "../secret")).isFalse();
        assertThat(ClaudeRecordCopy.copy(root.resolve("a"), root.resolve("b"), null)).isFalse();
        assertThat(ClaudeRecordCopy.copy(root.resolve("a"), root.resolve("a"), "rec")).isFalse();
    }
}
