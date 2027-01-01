package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * invariant — the system prompt names a conversation's remote servers from its setup alone, each by alias, host, directory and
 * what the host is (a customer server or an internal box), in alias order, and says nothing of them when the conversation has none.
 *
 * Rule: RD-C2
 */
class SandboxRemoteDirsTest {

    private final QuringSessionRemoteDirRepository rows = mock(QuringSessionRemoteDirRepository.class);
    private final SessionRemoteDirs dirs = mock(SessionRemoteDirs.class);
    private final SandboxRemoteDirs sandbox = new SandboxRemoteDirs(rows, dirs);

    @Test
    void eachDirectoryIsNamedWithItsHostAndKindAndNoneMeansNoBlock() {
        when(rows.findBySessionIdOrderByAttachedAtAscAliasAsc("s1")).thenReturn(List.of(
                new QuringSessionRemoteDir("s1", "web1", "acme", "/srv/acme", LocalDateTime.now()),
                new QuringSessionRemoteDir("s1", "box", "box-1", "~/app", LocalDateTime.now()),
                new QuringSessionRemoteDir("s1", "old", "gone", "/srv/old", LocalDateTime.now())));
        when(dirs.candidates("maker")).thenReturn(List.of(
                new SessionRemoteDirs.Candidate("acme", "customer", null, "customer_vpn", true, null, null, "/srv/acme"),
                new SessionRemoteDirs.Candidate("box-1", "fleet", 2, "vpn", true, null, "maker", null)));

        String prompt = sandbox.prompt("s1", "maker");

        assertThat(prompt).startsWith("원격 서버 (remote servers)")
                .contains("box = box-1:~/app (internal box); old = gone:/srv/old; web1 = acme:/srv/acme (customer server).")
                .contains("scp <alias>:<path> <local>").contains("at most 20 MB").doesNotContain("{dirs}");
        assertThat(sandbox.json("s1")).isEqualTo("[{\"alias\":\"box\",\"host\":\"box-1\",\"dir\":\"~/app\"},"
                + "{\"alias\":\"old\",\"host\":\"gone\",\"dir\":\"/srv/old\"},{\"alias\":\"web1\",\"host\":\"acme\",\"dir\":\"/srv/acme\"}]");

        when(rows.findBySessionIdOrderByAttachedAtAscAliasAsc("s2")).thenReturn(List.of());
        assertThat(sandbox.prompt("s2", "maker")).isNull();
        assertThat(sandbox.json("s2")).isNull();
    }
}
