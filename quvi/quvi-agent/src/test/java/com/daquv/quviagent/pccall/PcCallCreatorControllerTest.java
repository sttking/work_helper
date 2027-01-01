package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a registered server makes, reads and withdraws PC calls only with the value of its own turn, as that turn's person in that turn's
 * conversation under that server's name, and a malformed call is refused with its reason.
 *
 * Rule: SHL-C13, RD-I34
 */
class PcCallCreatorControllerTest {

    private final PcCallTokens tokens = mock(PcCallTokens.class);
    private final PcCalls calls = mock(PcCalls.class);
    private final ShipSends ships = mock(ShipSends.class);
    private final PcCallCreatorController controller = new PcCallCreatorController(tokens, calls, ships);

    PcCallCreatorControllerTest() {
        when(tokens.verify("good")).thenReturn(Optional.of(new PcCallTokens.Turn("maker", "s1", "ops")));
    }

    private static PcCallApi.Create body() {
        return new PcCallApi.Create("exec", "web-1", JsonMappers.DEFAULT.createObjectNode().put("command", "ls"), true, null, List.of());
    }

    @Test
    void nothingIsDoneWithoutAValueThatIsGoodForPcCalls() {
        for (String turn : new String[] {null, "nonsense"}) {
            assertThat(controller.create(turn, body()).getStatusCode()).as(String.valueOf(turn)).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(controller.cancel(turn, "c1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(calls, never()).create(any());
    }

    @Test
    void aRegisteredServerCannotMakeACallOfARemoteDirectorysKind() {
        for (String kind : new String[] {"remote_exec", "remote_pull", "remote_push", "secret_request"}) {
            PcCallApi.Create own = new PcCallApi.Create(kind, "web-1", JsonMappers.DEFAULT.createObjectNode().put("command", "ls"), true,
                    null, List.of());
            assertThat(controller.create("good", own).getStatusCode()).as(kind).isEqualTo(HttpStatus.FORBIDDEN);
        }
        verify(calls, never()).create(any());
    }

    @Test
    void aCallIsMadeAsTheTurnsPersonInTheTurnsConversationUnderTheServersName() {
        when(calls.create(any())).thenReturn("c1");

        ResponseEntity<?> r = controller.create("good", body());

        assertThat(r.getBody()).isEqualTo(new PcCallApi.Created("c1"));
        org.mockito.ArgumentCaptor<PcCalls.NewCall> made = org.mockito.ArgumentCaptor.forClass(PcCalls.NewCall.class);
        verify(calls).create(made.capture());
        assertThat(made.getValue().userId()).isEqualTo("maker");
        assertThat(made.getValue().sessionId()).isEqualTo("s1");
        assertThat(made.getValue().server()).isEqualTo("ops");
        assertThat(made.getValue().unasked()).isTrue();
        assertThat(made.getValue().kind()).isEqualTo("exec");
    }

    @Test
    void aCallThatIsNotWellFormedIsRefusedWithItsReason() {
        when(calls.create(any())).thenThrow(new PcCalls.Refused(413, "args is larger than 64 KB"));

        ResponseEntity<?> r = controller.create("good", body());

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(r.getBody().toString()).contains("args is larger than 64 KB");
        assertThat(controller.create("good", null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aDeliveryIsMadeOnlyAsItsChecksLeaveIt_andARefusalIsAnsweredInTheirWords() {
        PcCallApi.Create ship = new PcCallApi.Create(PcCalls.SHIP_SEND, "beta", JsonMappers.DEFAULT.createObjectNode(), false, null, null);
        when(ships.admit(any())).thenThrow(new PcCalls.Refused(403, "Domain beta is not a customer domain this person may use"));

        ResponseEntity<?> r = controller.create("good", ship);

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(r.getBody().toString()).contains("Domain beta is not a customer domain this person may use");
        verify(calls, never()).create(any());
    }

    @Test
    void theServerReadsItsOwnCallAndWaitsForItToEnd() throws Exception {
        PcCallApi.State waiting = new PcCallApi.State("c1", "pending", "exec", "web-1", null, null);
        PcCallApi.State done = new PcCallApi.State("c1", "done", "exec", "web-1", JsonMappers.DEFAULT.createObjectNode().put("ok", true), null);
        when(calls.state("c1", "ops", "s1")).thenReturn(Optional.of(waiting), Optional.of(waiting), Optional.of(done));

        ResponseEntity<?> r = controller.read("good", "c1", 5);

        assertThat(r.getBody()).isEqualTo(done);
        verify(calls, times(3)).state("c1", "ops", "s1");
    }

    @Test
    void withoutWaitingItAnswersAtOnceAndAnotherServersCallIsNotFound() throws Exception {
        PcCallApi.State waiting = new PcCallApi.State("c1", "pending", "exec", "web-1", null, null);
        when(calls.state("c1", "ops", "s1")).thenReturn(Optional.of(waiting));
        when(calls.state("c2", "ops", "s1")).thenReturn(Optional.empty());

        assertThat(controller.read("good", "c1", 0).getBody()).isEqualTo(waiting);
        assertThat(controller.read("good", "c2", 0).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(calls, times(1)).state("c1", "ops", "s1");
    }

    @Test
    void theServerWithdrawsItsOwnUnfinishedCall() {
        when(calls.cancel("c1", "ops", "s1")).thenReturn(true);

        assertThat(controller.cancel("good", "c1").getBody()).isEqualTo(new PcCallApi.Cancelled(true));
        assertThat(controller.cancel("good", "c2").getBody()).isEqualTo(new PcCallApi.Cancelled(false));
    }
}
