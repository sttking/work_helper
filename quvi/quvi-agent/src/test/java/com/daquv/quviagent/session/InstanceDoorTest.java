package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.store.SessionStore;

/**
 * boundary — what the deployment's switch reads and does on one instance: who opens new turns, how many turns are left and
 * whether the instance may be stopped, behind a secret of its own.
 *
 * Rule: DEP-D26
 */
@SpringBootTest(properties = {"quvi.agent.instance-id=door-a", "quvi.agent.instance-address=http://door-a:8020",
        "quvi.agent.instance-key=the-instance-key"})
@AutoConfigureMockMvc
class InstanceDoorTest {

    private static final String KEY = "Bearer the-instance-key";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AgentInstance self;

    @Test
    void theSwitchSeesTheTurnsLeftAndMayStopOnlyWhenNoneIs() throws Exception {
        mvc.perform(get("/internal/instance")).andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/instance/activate").header("Authorization", "Bearer other"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/instance/activate").header("Authorization", KEY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.instance", is("door-a"))).andExpect(jsonPath("$.state", is("active")))
                .andExpect(jsonPath("$.drained", is(false)));

        jdbc.update("UPDATE quring_active_instance SET instance_id = 'door-b'");
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, workflow_status, "
                + "workflow_start, owner_instance, owner_boot_id) VALUES ('door-turn', 'door-conversation', 1, 'AGENT', "
                + "'running', CURRENT_TIMESTAMP, ?, ?)", self.instanceId(), self.bootId());
        mvc.perform(get("/internal/instance").header("Authorization", KEY)).andExpect(jsonPath("$.state", is("draining")))
                .andExpect(jsonPath("$.active", is("door-b"))).andExpect(jsonPath("$.turns", is(1)))
                .andExpect(jsonPath("$.drained", is(false)));

        jdbc.update("UPDATE quring_workflow SET workflow_status = 'completed' WHERE workflow_id = 'door-turn'");
        jdbc.update("INSERT INTO quring_pc_call (call_id, session_id, user_id, server_name, call_kind, target, status, unasked, "
                + "created_at, expires_at, owner_instance, owner_boot_id) VALUES ('door-call', 'other', 'u', 'ship', 'remote_exec', "
                + "'acme', 'approved', TRUE, CURRENT_TIMESTAMP, TIMESTAMP '2999-01-01 00:00:00', ?, ?)", self.instanceId(), self.bootId());
        mvc.perform(get("/internal/instance").header("Authorization", KEY)).andExpect(jsonPath("$.state", is("draining")))
                .andExpect(jsonPath("$.calls", is(1))).andExpect(jsonPath("$.drained", is(false)));

        jdbc.update("UPDATE quring_pc_call SET status = 'done', finished_at = ? WHERE call_id = 'door-call'",
                LocalDateTime.now(ZoneOffset.UTC));
        mvc.perform(get("/internal/instance").header("Authorization", KEY)).andExpect(jsonPath("$.calls", is(1)))
                .andExpect(jsonPath("$.drained", is(false)));

        jdbc.update("UPDATE quring_pc_call SET collected_at = finished_at WHERE call_id = 'door-call'");
        mvc.perform(get("/internal/instance").header("Authorization", KEY)).andExpect(jsonPath("$.state", is("passive")))
                .andExpect(jsonPath("$.drained", is(true)));
    }

    @Test
    void anInstanceWhoseOrchestratorWillOpenATurnByItselfIsNotStopped() {
        InstanceRole role = mock(InstanceRole.class);
        when(role.holder()).thenReturn(Optional.of("door-b"));
        SessionService sessions = mock(SessionService.class);
        when(sessions.backgroundHere()).thenReturn(1);
        InstanceController door = new InstanceController(self, role, mock(SessionStore.class), sessions, mock(PcCalls.class), "the-instance-key", "container", true);

        InstanceController.Answer answer = (InstanceController.Answer) door.state(KEY).getBody();

        assertThat(answer.state()).isEqualTo("draining");
        assertThat(answer.background()).isEqualTo(1);
        assertThat(answer.drained()).isFalse();
    }

    @Test
    void twoInstancesAreSwitchedOnlyWhenEachCanReachTheOthersTurnsAndContainers() {
        assertThat(handover(true, "container", true)).isTrue();
        assertThat(handover(true, "none", false)).isTrue();
        assertThat(handover(true, "container", false)).isFalse();
        assertThat(handover(false, "container", true)).isFalse();
    }

    private boolean handover(boolean address, String tier, boolean boxesShared) {
        InstanceRole role = mock(InstanceRole.class);
        when(role.shared()).thenReturn(address);
        when(role.holder()).thenReturn(Optional.of("door-b"));
        InstanceController door = new InstanceController(self, role, mock(SessionStore.class), mock(SessionService.class),
                mock(PcCalls.class), "the-instance-key", tier, boxesShared);
        return ((InstanceController.Answer) door.state(KEY).getBody()).handover();
    }
}
