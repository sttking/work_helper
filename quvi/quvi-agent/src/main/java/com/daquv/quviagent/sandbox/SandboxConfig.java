package com.daquv.quviagent.sandbox;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.nativeapp.NetRelayToken;
import com.daquv.quviagent.remotedir.RemoteCallToken;
import com.daquv.quviagent.remotedir.SandboxRemoteDirs;
import com.daquv.quviagent.workspace.DocumentConverter;
import com.daquv.quviagent.workspace.Workspace;

/**
 * 샌드박스 단계의 배선 — {@code quvi.agent.sandbox.tier=none|container}(기본 none). 단계 0 은 docker 를 부르지도 찾지도 않는다:
 * 컨테이너 쪽 부품은 단계 1 에서만 선다. 알 수 없는 값은 설정을 읽는 자리에서 기동을 막는다.
 */
@Configuration
class SandboxConfig {

    @Bean
    SandboxSettings sandboxSettings(Environment env) {
        return SandboxSettings.read(env);
    }

    @Bean
    @ConditionalOnProperty(name = "quvi.agent.sandbox.tier", havingValue = "none", matchIfMissing = true)
    Executor interpreterExecutor(Workspace files) {
        return new InterpreterExecutor(files);
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "quvi.agent.sandbox.tier", havingValue = "container")
    static class Container {

        // 컨테이너를 띄우는 쪽과 주소를 찾는 쪽이 하나를 나눠 쓴다 — 뜬 것을 찾는 쪽이 알아야 한다.
        @Bean
        ChangeTrackingDocker sandboxDocker(SandboxSettings settings) {
            return new ChangeTrackingDocker(new CliDocker(settings.docker(), settings.connection()));
        }

        @Bean
        ContainerExecutor containerExecutor(SandboxSettings settings, ChangeTrackingDocker docker, Workspace files,
                                            QuringSandboxRepository repository, AgentInstance self,
                                            SandboxProfiles profiles, ObjectProvider<NetRelayToken> netTokens,
                                            ObjectProvider<RemoteCallToken> remoteTokens, ObjectProvider<SandboxRemoteDirs> remoteDirs,
                                            ObjectProvider<LeaseService> leases,
                                            @Value("${quvi.agent.coordination.stale-ms:90000}") long staleMs) {
            ContainerExecutor executor = new ContainerExecutor(files, docker, settings,
                    profiles, new DbSandboxRecords(repository, Math.max(1, staleMs / 1000)), self, Clock.systemUTC());
            leases.ifAvailable(executor::leases);
            netTokens.ifAvailable(tokens -> executor.netTokens(tokens::of));
            RemoteCallToken tokens = remoteTokens.getIfAvailable();
            SandboxRemoteDirs dirs = remoteDirs.getIfAvailable();
            if (tokens != null && dirs != null) {
                executor.remoteCalls(tokens::of, dirs::json);
                executor.remoteDirsPrompt((owner, session) -> dirs.prompt(session, owner));
            }
            return executor;
        }

        @Bean
        DocumentConverter documentConverter(SandboxSettings settings,
                                            @Value("${quvi.agent.preview.memory:1g}") String memory,
                                            @Value("${quvi.agent.preview.timeout-seconds:60}") int timeoutSeconds) {
            // 대화의 컨테이너를 건드리지 않는다 — 주소를 찾는 쪽이 알 일이 없어 따로 부른다.
            return new ContainerDocumentConverter(new CliDocker(settings.docker(), settings.connection()), settings, memory,
                    timeoutSeconds);
        }

        @Bean
        SandboxAddresses sandboxAddresses(SandboxSettings settings, ChangeTrackingDocker docker) {
            return new DockerSandboxAddresses(docker, settings.shared());
        }

        @Bean
        SandboxReaper sandboxReaper(ContainerExecutor executor) {
            return new SandboxReaper(executor);
        }
    }
}
