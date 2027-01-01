package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** invariant — a person's conversations run on that person's own directory, and the directory's name does not show who.
 *
 * Rule: AGH-C12
 */
class ClaudePerPersonCredentialsTest {

    @TempDir
    Path root;

    private static Path dir(com.daquv.quviagent.adapter.Lease lease) {
        return ((ClaudeLease.ConfigDir) lease).dir();
    }

    @Test
    void eachPersonGetsOwnDirectoryAndTheSamePersonTheSameOne() throws Exception {
        ClaudePerPersonCredentials source = new ClaudePerPersonCredentials(root.resolve("people"));
        Path kim = dir(source.acquire("kim@example.com", "s1"));
        Path lee = dir(source.acquire("lee@example.com", "s2"));
        assertThat(kim).isNotEqualTo(lee);
        assertThat(dir(source.acquire("kim@example.com", "s3"))).as("another conversation of the same person").isEqualTo(kim);
        assertThat(Files.isDirectory(kim)).isTrue();
        assertThat(kim.getFileName().toString()).doesNotContain("kim").doesNotContain("example");
    }

    @Test
    void aConversationWithoutAnOwnerGetsNoLease() {
        ClaudePerPersonCredentials source = new ClaudePerPersonCredentials(root);
        assertThatThrownBy(() -> source.acquire(null, "s1")).isInstanceOf(IllegalStateException.class);
    }
}
