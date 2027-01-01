package com.daquv.quviagent.coordination;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * invariant — 운영자가 이름을 정해 준 배포는 뜨자마자 같은 이름의 이전 boot 가 돌리던 턴을 시간을 기다리지 않고 끝내고, 이름을 정하지
 * 않았거나 다른 이름의 턴은 건드리지 않는다.
 */
@SpringBootTest(properties = "quvi.agent.instance-id=node-fixed")
class ExplicitInstanceIdTest {

    @Autowired
    private AgentInstance self;
    @Autowired
    private AgentSweep sweep;
    @Autowired
    private JdbcTemplate jdbc;

    private void insertRunningWorkflow(String workflowId, String instanceId, String bootId) {
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, "
                + "workflow_status, workflow_start, owner_instance, owner_boot_id) VALUES (?, ?, 1, 'AGENT', 'running', "
                + "CURRENT_TIMESTAMP, ?, ?)", workflowId,
                "conv-" + workflowId, instanceId, bootId);
    }

    @Test
    void aStartupEndsTheWorkflowsOfTheEarlierBootOfTheSameNameAtOnce() {
        assertThat(self.explicit()).isTrue();
        assertThat(self.instanceId()).isEqualTo("node-fixed");
        String id = UUID.randomUUID().toString().substring(0, 8);
        insertRunningWorkflow("earlier-" + id, "node-fixed", "boot-earlier");
        insertRunningWorkflow("mine-" + id, "node-fixed", self.bootId());
        insertRunningWorkflow("elsewhere-" + id, "node-other", "boot-x");

        sweep.startup();

        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?", String.class,
                "earlier-" + id)).isEqualTo("interrupted");
        assertThat(jdbc.queryForObject("SELECT interrupted_reason FROM quring_workflow WHERE workflow_id = ?",
                String.class, "earlier-" + id)).isEqualTo("restarted");
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?", String.class,
                "mine-" + id)).isEqualTo("running");
        assertThat(jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?", String.class,
                "elsewhere-" + id)).isEqualTo("running");
    }
}
