package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.nativeapp.SessionPcNets;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the desktop app reads and answers a person's calls with that person's sign-in cookie alone, a write from another
 * site's page is refused, another person's call is a 404, and the stop button turns the person's network off and refuses what waits.
 * A pushed file is read only by its person's app from the process that holds it, and a result is read to its bound. A call on a
 * server the person may no longer use is not decided, flagged or read from, nor answered — except an internal box's result. A part
 * of a file read from the PC says where the next one starts, also when it did not fit. A package that stops coming is never answered
 * as a whole one: the app reads why, or its download is cut.
 *
 * Rule: PCF-I19, PCF-C3, PCF-C6, SHL-C11, SHL-C12, SHL-C14, RD-C4, RD-A20, RD-I29, RD-I30
 */
class PcCallAppControllerTest {

    private static final String GRANTED = "g-abcDEF123456";

    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final PcCalls calls = mock(PcCalls.class);
    private final SessionPcNets nets = mock(SessionPcNets.class);
    private final ShipSends ships = mock(ShipSends.class);
    private final PcCallAppController controller = new PcCallAppController(sessions, accounts,
            IssuerSettings.of("https://quring.example", "", Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofDays(30)),
            calls, nets, ships);

    PcCallAppControllerTest() {
        when(sessions.peek("cookie")).thenReturn(Optional.of("maker"));
        when(accounts.usable("maker")).thenReturn(Optional.of(mock(Account.class)));
    }

    private static final String HERE = "https://quring.example";

    @Test
    void nothingIsReadOrChangedWithoutALiveSignIn() throws Exception {
        assertThat(controller.pending(null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.decision("bad", HERE, "c1", new PcCallApi.Decision(true, "pc", null, null)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.result("bad", HERE, "c1", body(new PcCallApi.Result(true, 0, "", "", null))).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.stopAll("bad", HERE).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(calls, never()).decision(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any(),
                org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    void thePersonsWaitingCallsAreListedForTheCapabilitiesTheAppSays() {
        PcCallApi.Pending call = new PcCallApi.Pending("c1", "ops", "web-1", "exec", null, new PcCallApi.Conversation("s1", "t"), "a", "b", false, null);
        when(calls.pending("maker", Set.of("net", "secret"))).thenReturn(List.of(call));

        ResponseEntity<?> r = controller.pending("cookie", " net, secret ,,");

        assertThat(r.getBody()).isEqualTo(List.of(call));
        assertThat(r.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void aDecisionFromAnotherSitesPageIsRefusedAndTheAppsOwnCallIsTaken() {
        when(calls.decision("c1", "maker", true, "pc", null, false, null, false, null)).thenReturn(Optional.of(new PcCallApi.Decided(true)));

        assertThat(controller.decision("cookie", "https://evil.example", "c1", new PcCallApi.Decision(true, "pc", null, null)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        verify(calls, never()).decision(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any(),
                org.mockito.ArgumentMatchers.anyBoolean(), any());

        for (String origin : new String[] {HERE, null}) {
            ResponseEntity<?> r = controller.decision("cookie", origin, "c1", new PcCallApi.Decision(true, "pc", null, null));
            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(r.getBody()).isEqualTo(new PcCallApi.Decided(true));
        }
    }

    @Test
    void aDecisionAnotherDeviceWonIsOkFalseAndAnotherPersonsCallIsNotFound() {
        when(calls.decision("c1", "maker", true, "pc", null, false, null, false, null)).thenReturn(Optional.of(new PcCallApi.Decided(false)));
        when(calls.decision("c2", "maker", true, "pc", null, false, null, false, null)).thenReturn(Optional.empty());

        assertThat(controller.decision("cookie", null, "c1", new PcCallApi.Decision(true, "pc", null, null)).getBody()).isEqualTo(new PcCallApi.Decided(false));
        assertThat(controller.decision("cookie", null, "c2", new PcCallApi.Decision(true, "pc", null, null)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.decision("cookie", null, "c1", new PcCallApi.Decision(null, "pc", null, null)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aCallOnAServerThePersonMayNoLongerUseIs403_butAnInternalBoxsResultIsStillTaken() throws Exception {
        PcCallApi.Result result = new PcCallApi.Result(true, 0, "out", null, null);
        when(calls.isOf("c1", "maker")).thenReturn(true);
        when(calls.mayUse("c1", "maker")).thenReturn(false);
        when(calls.mayAnswer("c1", "maker")).thenReturn(true);
        when(calls.result("c1", "maker", result)).thenReturn(Optional.of(new PcCallApi.Resulted(true, "done", 0)));

        assertThat(controller.decision("cookie", null, "c1", new PcCallApi.Decision(true, "pc", null, null)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        verify(calls).closeEnded("c1", "maker");
        assertThat(controller.flag("cookie", null, "c1", new PcCallApi.Flag(null)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.content("cookie", "c1").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(calls, never()).decision(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any(),
                org.mockito.ArgumentMatchers.anyBoolean(), any());
        assertThat(controller.result("cookie", null, "c1", body(result)).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(calls.mayAnswer("c1", "maker")).thenReturn(false);
        assertThat(controller.result("cookie", null, "c1", body(result)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void aTakeUpRefusedNowIsOkFalseWithItsWords() {
        when(calls.isOf("c1", "maker")).thenReturn(true);
        when(calls.mayUse("c1", "maker")).thenReturn(true);
        when(calls.decision("c1", "maker", true, "pc", null, false, null, false, null)).thenReturn(Optional.of(new PcCallApi.Decided(false, "switched off")));

        assertThat(controller.decision("cookie", null, "c1", new PcCallApi.Decision(true, "pc", null, null)).getBody())
                .isEqualTo(new PcCallApi.Decided(false, "switched off"));
    }

    @Test
    void aResultIsOkOnceAndAClosedCallIs409() throws Exception {
        PcCallApi.Result result = new PcCallApi.Result(true, 0, "out", null, null);
        when(calls.result("c1", "maker", result)).thenReturn(Optional.of(new PcCallApi.Resulted(true, "done", 0)));
        when(calls.result("c2", "maker", result)).thenReturn(Optional.of(new PcCallApi.Resulted(false, null, null)));
        when(calls.result("c3", "maker", result)).thenReturn(Optional.empty());

        assertThat(controller.result("cookie", null, "c1", body(result)).getBody()).isEqualTo(new PcCallApi.Resulted(true, "done", 0));
        assertThat(controller.result("cookie", null, "c2", body(result)).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(controller.result("cookie", null, "c3", body(result)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aFlagIsForTheirOwnCall() {
        when(calls.isOf("c1", "maker")).thenReturn(true);
        when(calls.mayUse("c1", "maker")).thenReturn(true);
        when(calls.flag("c1", "maker", "should have asked")).thenReturn(true);

        assertThat(controller.flag("cookie", null, "c1", new PcCallApi.Flag("should have asked")).getBody()).isEqualTo(new PcCallApi.Flagged(true));
        assertThat(controller.flag("cookie", null, "other", new PcCallApi.Flag(null)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aPushedFileIsServedOnlyToItsPersonByTheProcessThatHoldsItAndAResultIsReadToItsBound() throws Exception {
        Path file = Files.createTempFile("pc-call", ".push");
        Files.write(file, new byte[] {1, 2, 3});
        when(calls.pushContent("c1", "maker")).thenReturn(new PcCalls.PushContent.Here(file));
        when(calls.pushContent("c2", "maker")).thenReturn(new PcCalls.PushContent.Elsewhere());
        when(calls.pushContent("c3", "maker")).thenReturn(new PcCalls.PushContent.None());

        ResponseEntity<?> served = controller.content("cookie", "c1");
        assertThat(served.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(served.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_OCTET_STREAM);
        assertThat(served.getHeaders().getContentLength()).isEqualTo(3);
        ResponseEntity<?> elsewhere = controller.content("cookie", "c2");
        assertThat(elsewhere.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(elsewhere.getBody().toString()).contains("이 서버 인스턴스에 없어요");
        assertThat(controller.content("cookie", "c3").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.content(null, "c1").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        MockHttpServletRequest tooLarge = new MockHttpServletRequest();
        tooLarge.setContent(new byte[PcCallAppController.RESULT_BODY_MAX + 1]);
        assertThat(controller.result("cookie", null, "c1", tooLarge).getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        MockHttpServletRequest notJson = new MockHttpServletRequest();
        notJson.setContent("[1".getBytes(StandardCharsets.UTF_8));
        assertThat(controller.result("cookie", null, "c1", notJson).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aPartOfAFileIsAnsweredWithWhereTheNextOneStarts() throws Exception {
        when(calls.part("c1", "maker", 0, new byte[] {1, 2})).thenReturn(new PcCalls.Part.Taken(2));
        when(calls.part("c1", "maker", 9, new byte[] {1, 2})).thenReturn(new PcCalls.Part.Elsewhere(2));
        when(calls.part("c1", "maker", 2, new byte[] {1, 2})).thenReturn(new PcCalls.Part.TooLarge(3));
        when(calls.part("c2", "maker", 0, new byte[] {1, 2})).thenReturn(new PcCalls.Part.None());

        assertThat(controller.part("cookie", null, "c1", 0, bytes(1, 2)).getBody()).isEqualTo(new PcCallApi.PartTaken(2));
        ResponseEntity<?> elsewhere = controller.part("cookie", null, "c1", 9, bytes(1, 2));
        assertThat(elsewhere.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(elsewhere.getBody()).isEqualTo(new PcCallApi.PartElsewhere("pccall.offset", 2));
        assertThat(controller.part("cookie", null, "c1", 2, bytes(1, 2)).getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(controller.part("cookie", null, "c2", 0, bytes(1, 2)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.part("cookie", null, "c1", -1, bytes(1, 2)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(controller.part("cookie", "https://evil.example", "c1", 0, bytes(1, 2)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.part(null, null, "c1", 0, bytes(1, 2)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        MockHttpServletRequest tooLarge = new MockHttpServletRequest();
        tooLarge.setContent(new byte[PcCallAppController.PART_MAX + 1]);
        assertThat(controller.part("cookie", null, "c1", 0, tooLarge).getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
    }

    @Test
    void aListChangedInTheAppsWindowIsNotedForTheSignedInPersonOnly() {
        PcCallApi.ListChanged change = new PcCallApi.ListChanged("block", 2, null);

        assertThat(controller.listChanged(null, null, change).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.listChanged("cookie", "https://evil.example", change).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.listChanged("cookie", null, new PcCallApi.ListChanged("C:\\x", 1, null)).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(calls, never()).listChanged(any(), any(), anyInt(), any());

        assertThat(controller.listChanged("cookie", null, change).getBody()).isEqualTo(new PcCallApi.ListNoted(true));
        verify(calls).listChanged("maker", "block", 2, null);
    }

    @Test
    void aGrantIsNotedWithoutItsPlaceAndForTheSignedInPersonOnly() {
        PcCallApi.GrantChanged granted = new PcCallApi.GrantChanged("grant", "g-abcDEF123456", "conversation", false, "s1", null, "pc");

        assertThat(controller.grantChanged(null, null, granted).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.grantChanged("cookie", "https://evil.example", granted).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        for (PcCallApi.GrantChanged wrong : List.of(
                new PcCallApi.GrantChanged("grant", "D:\\work", "conversation", false, "s1", null, "pc"),
                new PcCallApi.GrantChanged("grant", "g-abcDEF123456", "D:\\work", false, "s1", null, "pc"),
                new PcCallApi.GrantChanged("end", "g-abcDEF123456", "standing", false, null, "D:\\work", "pc"),
                new PcCallApi.GrantChanged("move", "g-abcDEF123456", "standing", false, null, null, "pc"))) {
            assertThat(controller.grantChanged("cookie", null, wrong).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        verify(calls, never()).grantChanged(any(), any());

        assertThat(controller.grantChanged("cookie", null, granted).getBody()).isEqualTo(new PcCallApi.ListNoted(true));
        verify(calls).grantChanged("maker", granted);
    }

    @Test
    void whichConversationsAreGoneIsToldToTheSignedInPersonForAtMost200() {
        PcCallApi.GrantedConversations asked = new PcCallApi.GrantedConversations(List.of("s1", "s2"));
        when(calls.gone("maker", List.of("s1", "s2"))).thenReturn(List.of("s2"));
        when(calls.withdrawnGrants("maker")).thenReturn(List.of(GRANTED));

        assertThat(controller.gone(null, null, asked).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.gone("cookie", "https://evil.example", asked).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.gone("cookie", null, new PcCallApi.GrantedConversations(java.util.Collections.nCopies(201, "s1")))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(controller.gone("cookie", null, asked).getBody()).isEqualTo(new PcCallApi.GoneConversations(List.of("s2"), List.of(GRANTED)));
    }

    private static MockHttpServletRequest bytes(int... values) {
        byte[] content = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            content[i] = (byte) values[i];
        }
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent(content);
        return request;
    }

    private static MockHttpServletRequest body(PcCallApi.Result result) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent(JsonMappers.DEFAULT.writeValueAsBytes(result));
        return request;
    }

    @Test
    void theStopButtonTurnsTheNetworkOffAndRefusesWhatWaits() {
        when(nets.turnOffAll("maker")).thenReturn(3);

        ResponseEntity<?> r = controller.stopAll("cookie", HERE);

        assertThat(r.getBody()).isEqualTo(new PcCallAppController.StopAll(true, 3));
        verify(calls).refuseWaiting(eq("maker"), anyString());
        assertThat(controller.stopAll("cookie", "https://evil.example").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void theCapabilityHeaderIsReadAsAShortList() {
        assertThat(PcCallAppController.capabilities(null)).isEmpty();
        assertThat(PcCallAppController.capabilities("net,secret, seal ,x".repeat(1))).containsExactly("net", "secret", "seal", "x");
        assertThat(PcCallAppController.capabilities("a".repeat(30) + ",ok")).containsExactly("ok");
    }

    @Test
    void aPackageThatStopsComing_isAnErrorInWordsBeforeItsFirstBytesAreOut_andACutDownloadAfter() throws Exception {
        PcCalls.ShipCall call = new PcCalls.ShipCall("c1", "packager", "maker", "acme", JsonMappers.DEFAULT.createObjectNode());
        when(calls.approvedShip("c1", "maker")).thenReturn(Optional.of(call));

        HttpResponse<InputStream> early = stopsAfter(10);
        when(ships.open(call, null)).thenReturn(early);
        MockHttpServletResponse told = new MockHttpServletResponse();
        controller.shipPackage("cookie", "c1", null, told);
        assertThat(told.getStatus()).isEqualTo(502);
        assertThat(told.getHeader("Content-Length")).as("the package's length is not the error's").isNull();
        assertThat(JsonMappers.DEFAULT.readTree(told.getContentAsByteArray()).path("message").asText()).isEqualTo("stopped");

        HttpResponse<InputStream> late = stopsAfter(100_000);
        when(ships.open(call, null)).thenReturn(late);
        assertThatThrownBy(() -> controller.shipPackage("cookie", "c1", null, new MockHttpServletResponse()))
                .isInstanceOf(ShipSends.Unreadable.class);
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<InputStream> stopsAfter(int bytes) {
        HttpResponse<InputStream> res = mock(HttpResponse.class);
        when(res.statusCode()).thenReturn(200);
        when(res.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Length", List.of("200000")), (k, v) -> true));
        when(res.body()).thenReturn(new SequenceInputStream(new ByteArrayInputStream(new byte[bytes]), new InputStream() {
            @Override
            public int read() throws IOException {
                throw new ShipSends.Unreadable("stopped");
            }
        }));
        return res;
    }
}
