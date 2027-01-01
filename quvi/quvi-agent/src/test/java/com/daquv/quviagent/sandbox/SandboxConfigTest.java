package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.workspace.AttachmentCaps;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;

/**
 * invariant — the default tier is none and loads with no docker client and no container part; {@code container} builds the
 * container executor and its sweep; a tier that does not exist (or is not built yet) stops the start with its name.
 *
 * Rule: SBX-I1
 */
class SandboxConfigTest {

    @TempDir
    Path root;

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(SandboxConfig.class)
                .withBean(Workspace.class, () -> SessionWorkspaceService.at(root, 1 << 20, 7))
                .withBean(AttachmentCaps.class, () -> mock(AttachmentCaps.class))
                .withBean(QuringSandboxRepository.class, () -> mock(QuringSandboxRepository.class))
                .withBean(SandboxProfiles.class, () -> mock(SandboxProfiles.class))
                .withBean(AgentInstance.class, () -> new AgentInstance("a", "b"));
    }

    @Test
    void noneIsTheDefaultAndNeedsNoContainerPart() {
        runner().run(ctx -> {
            assertThat(ctx).hasSingleBean(Executor.class);
            assertThat(ctx.getBean(Executor.class)).isInstanceOf(InterpreterExecutor.class);
            assertThat(ctx.getBean(Executor.class).tier()).isEqualTo(SandboxTier.TIER_0);
            assertThat(ctx).doesNotHaveBean(SandboxReaper.class).doesNotHaveBean(ContainerExecutor.class);
        });
    }

    @Test
    void containerBuildsTheContainerExecutorAndItsSweepWithoutCallingDocker() {
        runner().withPropertyValues("quvi.agent.sandbox.tier=container", "quvi.agent.sandbox.docker=/nonexistent/docker")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(Executor.class);
                    assertThat(ctx.getBean(Executor.class)).isInstanceOf(ContainerExecutor.class);
                    assertThat(ctx.getBean(Executor.class).shell()).isEqualTo(Executor.SHELL_PROCESS);
                    assertThat(ctx).hasSingleBean(SandboxReaper.class);
                });
    }

    @Test
    void aTierThatIsNotThereStopsTheStartNamingIt() {
        runner().withPropertyValues("quvi.agent.sandbox.tier=pod").run(
                ctx -> assertThat(ctx.getStartupFailure()).hasRootCauseMessage("sandbox tier pod 는 아직 없다 — none 또는 container"));
        runner().withPropertyValues("quvi.agent.sandbox.tier=vm").run(
                ctx -> assertThat(ctx.getStartupFailure()).hasRootCauseMessage("sandbox tier 는 none|container|pod 이다: vm"));
    }
}
