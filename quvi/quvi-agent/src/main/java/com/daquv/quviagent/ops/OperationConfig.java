package com.daquv.quviagent.ops;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.license.DeploymentLicense;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.mcpregistry.McpServers;
import com.daquv.quviagent.store.WorkflowRecords;

@Configuration
class OperationConfig {

    @Bean
    ProcessLimits processLimits() {
        return new ProcessLimits();
    }

    @Bean
    ProcessLimitWatch processLimitWatch(ProcessLimits limits) {
        return new ProcessLimitWatch(limits, Clock.systemUTC());
    }

    @Bean
    OperationTools operationTools(QuringLogs logs, WorkflowRecords records, LlmRegistry models, McpServers servers,
                                  DeploymentLicense license, AgentInstance instance, ProcessLimits processes) {
        Clock clock = Clock.systemUTC();
        return new OperationTools(logs, records,
                new GetAgentStatusTool.StatusSources(models, servers, license, instance, logs, records, processes, clock), clock);
    }
}
