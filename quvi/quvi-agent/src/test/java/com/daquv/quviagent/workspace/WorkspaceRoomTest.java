package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Purpose: invariant — with no limit on size the server's disk is what stops a file: one that would leave less than the space
 * kept free is refused, and one that runs out of room on the way leaves nothing behind.
 *
 * Rule: SBX-I11
 */
class WorkspaceRoomTest {

    private static final long MB = 1024L * 1024;

    @TempDir
    Path root;

    private static InputStream zeros(long bytes) {
        return new InputStream() {
            private long left = bytes;

            @Override
            public int read() {
                return left-- > 0 ? 0 : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (left <= 0) {
                    return -1;
                }
                int n = (int) Math.min(len, left);
                left -= n;
                return n;
            }
        };
    }

    @Test
    void aFileIsTakenOnlyWhileItsCopiesLeaveTheSpaceKeptFree() {
        SessionWorkspaceService files = SessionWorkspaceService.withRoom(root, 100 * MB, r -> 130 * MB);

        assertThat(files.room()).as("a file stands up to three times on the way to the sandbox").isEqualTo(10 * MB);
        files.requireRoom(10 * MB);
        assertThatThrownBy(() -> files.requireRoom(10 * MB + 1)).isInstanceOf(NoRoomException.class);
        assertThat(files.hasRoomFor(Long.MAX_VALUE)).isFalse();
    }

    @Test
    void whatWasReceivedIsDeletedWhenTheDiskRunsShortOnTheWay() throws Exception {
        AtomicLong usable = new AtomicLong(1000 * MB);
        SessionWorkspaceService files = SessionWorkspaceService.withRoom(root, 100 * MB, r -> usable.getAndAdd(-450 * MB));

        assertThatThrownBy(() -> files.receiveKeepingRoom(zeros(64 * MB), 0)).isInstanceOf(NoRoomException.class);

        try (Stream<Path> left = Files.list(root.resolve(".incoming"))) {
            assertThat(left).isEmpty();
        }
    }

    @Test
    void withNoSpaceKeptFreeNothingIsAsked() {
        assertThat(SessionWorkspaceService.withRoom(root, 0, r -> 0).room()).isEqualTo(Long.MAX_VALUE);
    }
}
