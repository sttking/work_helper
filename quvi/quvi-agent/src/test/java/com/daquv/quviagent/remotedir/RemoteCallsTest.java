package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.allowance.Scope;
import com.daquv.quviagent.commandrule.AlwaysAskPatterns;
import com.daquv.quviagent.commandrule.CommandRulesService;
import com.daquv.quviagent.commandrule.RuleKind;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — the sandbox's command makes a PC call only with the conversation's token, in a turn of the conversation's maker,
 * for an alias the conversation has on a host its maker may use now, while the maker's app is linked; every other ask is refused
 * in words before any call. A call that is made carries the command rules' judgement, is asked whatever the rules say when it
 * names secret slots or runs sudo, and is asked when its command, its path or its directory contains one of that host's always-ask
 * patterns; it is listed only to an app that says it can run, keep slots and ask an internal box's call.
 * An scp path stays inside the directory as written, a pull is a read and a push a write that is always asked, a file is at most
 * 20 MB and is moved only while this instance holds the maker's link, and a slot on a domain whose account quring keeps is
 * refused, all in words.
 *
 * Rule: RD-I4, RD-I6, RD-I8, RD-I10, RD-I11, RD-I22, RD-I24, RD-I33, RD-C2, RD-C3, RD-A8, RD-A10
 */
class RemoteCallsTest {

    @TempDir
    Path tmp;

    private final RemoteCallToken tokens = mock(RemoteCallToken.class);
    private final SessionOwners owners = mock(SessionOwners.class);
    private final QuringSessionRemoteDirRepository rows = mock(QuringSessionRemoteDirRepository.class);
    private final SessionRemoteDirs dirs = mock(SessionRemoteDirs.class);
    private final NativeLinks links = mock(NativeLinks.class);
    private final PcCalls calls = mock(PcCalls.class);
    private final AlwaysAskPatterns patterns = mock(AlwaysAskPatterns.class);
    private final Allowances allowances = mock(Allowances.class);
    private RemoteCalls remote;

    private static final RemoteCalls.Caller MAKERS_TURN = new RemoteCalls.Caller("s1", "maker", "maker");

    @BeforeEach
    void setUp() throws Exception {
        Path domains = Files.createDirectory(tmp.resolve("domains"));
        Files.writeString(domains.resolve(".env.acme"), "TARGET_HOST=192.0.2.50\nTARGET_DIR=/srv/acme\nSHIP_AGENT_ALLOWED=true\n");
        Files.writeString(domains.resolve(".env.kept"), "TARGET_HOST=192.0.2.60\nTARGET_DIR=/srv/kept\nSHIP_AGENT_ALLOWED=true\n"
                + "SHIP_AUTH=password\n");
        RemoteDirSettings settings = new RemoteDirSettings("", domains.toString(), "", List.of());
        remote = new RemoteCalls(tokens, owners, rows, dirs, new CustomerDomainStore(settings), links, new CommandRulesService(settings),
                patterns, allowances, calls);
        attach("web1", "acme", "/srv/acme");
        attach("box", "box-1", "~/app");
        attach("kept", "kept", "/srv/kept");
        when(dirs.candidates("maker")).thenReturn(List.of(
                new SessionRemoteDirs.Candidate("acme", "customer", null, "customer_vpn", true, null, null, "/srv/acme"),
                new SessionRemoteDirs.Candidate("kept", "customer", null, "customer_vpn", true, null, null, "/srv/kept"),
                new SessionRemoteDirs.Candidate("box-1", "fleet", 2, "vpn", true, null, "maker", null)));
        when(links.isReachable("maker")).thenReturn(true);
        when(calls.create(any(), any())).thenReturn("0123abcd");
    }

    private void attach(String alias, String host, String dir) {
        when(rows.findById(new QuringSessionRemoteDir.Key("s1", alias)))
                .thenReturn(Optional.of(new QuringSessionRemoteDir("s1", alias, host, dir, LocalDateTime.now())));
    }

    private static ObjectNode exec(String alias, String command) {
        return JsonMappers.DEFAULT.createObjectNode().put("alias", alias).put("command", command);
    }

    private PcCalls.NewCall made() {
        ArgumentCaptor<PcCalls.NewCall> made = ArgumentCaptor.forClass(PcCalls.NewCall.class);
        verify(calls).create(made.capture(), any());
        return made.getValue();
    }

    @Test
    void aTokenNamesItsConversationOnlyWhileTheConversationCanStillRun() {
        when(tokens.sessionOf("good")).thenReturn(Optional.of("s1"));
        when(tokens.sessionOf("ended")).thenReturn(Optional.of("s2"));
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", "maker", SessionOwners.State.ACTIVE)));
        when(owners.of("s2")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ENDED)));

        assertThat(remote.caller("Bearer good")).contains(MAKERS_TURN);
        assertThat(remote.caller("Bearer ended")).isEmpty();
        assertThat(remote.caller("Bearer nonsense")).isEmpty();
        assertThat(remote.caller(null)).isEmpty();
    }

    @Test
    void whatTheMakerChoseNotToBeAskedAboutRunsAtOnceButNotPastAPatternOrSudo() {
        when(allowances.standsOn(new Scope("maker", "s1", "ship", "acme", "/srv/acme", "systemctl restart app"))).thenReturn(Set.of("laptop"));
        when(allowances.standsOn(new Scope("maker", "s1", "ship", "acme", "/srv/acme", "sudo systemctl restart app"))).thenReturn(Set.of("laptop"));

        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "systemctl restart app"));
        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "systemctl restart other"));
        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "sudo systemctl restart app"));
        when(patterns.of(RuleKind.CUSTOMER, "acme")).thenReturn(List.of("restart"));
        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "systemctl restart app"));

        ArgumentCaptor<PcCalls.NewCall> made = ArgumentCaptor.forClass(PcCalls.NewCall.class);
        verify(calls, times(4)).create(made.capture(), any());
        assertThat(made.getAllValues()).extracting(PcCalls.NewCall::unasked).containsExactly(true, false, false, false);
    }

    @Test
    void whatWasChosenOnAPcThatIsNotLinkedIsAskedOnTheOneThatIs() {
        when(allowances.standsOn(any())).thenReturn(Set.of("desktop"));
        when(links.devicesAnywhere("maker")).thenReturn(List.of(new NativeLinks.Device("maker", "laptop", "1.0.0", Instant.now())));
        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "systemctl restart app"));
        when(links.devicesAnywhere("maker")).thenReturn(List.of(new NativeLinks.Device("maker", "laptop", "1.0.0", Instant.now()),
                new NativeLinks.Device("maker", "desktop", "1.0.0", Instant.now())));
        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "systemctl restart app"));

        ArgumentCaptor<PcCalls.NewCall> made = ArgumentCaptor.forClass(PcCalls.NewCall.class);
        verify(calls, times(2)).create(made.capture(), any());
        assertThat(made.getAllValues()).extracting(PcCalls.NewCall::unasked).containsExactly(false, true);
    }

    @Test
    void sudoByAPathOrInsideAShellsCodeIsAskedThoughARememberedApprovalStands() {
        when(allowances.standsOn(any())).thenReturn(Set.of("laptop"));

        for (String command : List.of("/usr/bin/sudo systemctl restart x", "bash -c \"sudo reboot\"")) {
            for (String alias : List.of("web1", "box")) {
                JsonNode judged = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec(alias, command)).body().path("judgement");
                assertThat(judged.path("verdict").asText()).as(alias + ": " + command).isEqualTo("ask");
                assertThat(judged.path("reasons").get(0).path("part").asText()).isEqualTo("sudo");
            }
        }
    }

    @Test
    void anotherParticipantsTurnMakesNoCallAndIsToldTheRemoteDirectoriesAreTheMakers() {
        for (RemoteCalls.Caller turn : List.of(new RemoteCalls.Caller("s1", "maker", "guest"), new RemoteCalls.Caller("s1", "maker", null))) {
            for (RemoteCalls.Op op : List.of(RemoteCalls.Op.EXEC, RemoteCalls.Op.SECRET)) {
                RemoteCalls.Answer a = remote.make(turn, op, exec("web1", "ls"));
                assertThat(a.status()).isEqualTo(403);
                assertThat(a.body().path("refused").asText()).contains("대화를 만든 사람의 것");
            }
        }
        verify(calls, never()).create(any(), any());
    }

    @Test
    void anAliasTheConversationDoesNotHaveAHostThatCannotBeUsedNowAndAnUnlinkedAppAreRefusedBeforeAnyCall() {
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web9", "ls")).body().path("refused").asText())
                .contains("'web9' 원격 서버가 없어").contains("EditRemoteServers");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("Bad Alias", "ls")).status()).isEqualTo(403);

        when(dirs.candidates("maker")).thenReturn(List.of(
                new SessionRemoteDirs.Candidate("acme", "customer", null, "customer_vpn", false, "이 서버의 '대화 에이전트 허용'이 꺼져 있어요.", null, null)));
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "ls")).body().path("refused").asText())
                .contains("지금 쓸 수 없어").contains("대화 에이전트 허용");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("box", "ls")).body().path("refused").asText())
                .as("a host that is no longer a candidate").contains("지금 쓸 수 없어");

        when(dirs.candidates("maker")).thenReturn(List.of(
                new SessionRemoteDirs.Candidate("acme", "customer", null, "customer_vpn", true, null, null, "/srv/acme")));
        when(links.isReachable("maker")).thenReturn(false);
        RemoteCalls.Answer unlinked = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "ls"));
        assertThat(unlinked.status()).isEqualTo(403);
        assertThat(unlinked.body().path("refused").asText()).contains("데스크톱 앱이 연결돼 있지 않아");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.SECRET,
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", "외부 API 키")).body().path("refused").asText())
                .contains("값을 채팅에 붙여 넣지 말라고");
        verify(calls, never()).create(any(), any());
    }

    @Test
    void anEmptyCommandOneWithANulOneTooLongAndBadSlotNamesAreRefused() {
        for (String command : new String[] {"", "   ", "ls\u0000", "x".repeat(RemoteCalls.COMMAND_MAX + 1)}) {
            assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", command)).status()).isEqualTo(403);
        }
        ObjectNode badSlot = exec("web1", "echo $key");
        badSlot.putArray("secrets").add("key");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, badSlot).body().path("refused").asText()).contains("비밀값 칸 이름");
        verify(calls, never()).create(any(), any());
    }

    @Test
    void aReadOnCustomerServerRunsAtOnceAndIsListedToAnAppThatRunsRemoteCalls() {
        RemoteCalls.Answer a = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "cat app.log | grep ERROR"));

        assertThat(a.status()).isEqualTo(200);
        assertThat(a.body().path("id").asText()).isEqualTo("0123abcd");
        assertThat(a.body().path("status").asText()).isEqualTo("waiting");
        assertThat(a.body().path("judgement").path("verdict").asText()).isEqualTo("auto");
        PcCalls.NewCall call = made();
        assertThat(call.sessionId()).isEqualTo("s1");
        assertThat(call.userId()).isEqualTo("maker");
        assertThat(call.server()).isEqualTo("ship");
        assertThat(call.kind()).isEqualTo("remote_exec");
        assertThat(call.target()).isEqualTo("acme");
        assertThat(call.unasked()).isTrue();
        assertThat(call.requires()).containsExactly("remote");
        assertThat(call.arguments().toString()).isEqualTo("{\"command\":\"cat app.log | grep ERROR\",\"dir\":\"/srv/acme\",\"alias\":\"web1\"}");
    }

    @Test
    void aWriteOnACustomerServerIsAskedWithTheRulesReasons() {
        RemoteCalls.Answer a = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "rm -f app.log"));

        assertThat(a.body().path("status").asText()).isEqualTo("asking");
        assertThat(a.body().path("judgement").path("verdict").asText()).isEqualTo("ask");
        assertThat(a.body().path("judgement").path("reasons")).isNotEmpty();
        assertThat(made().unasked()).isFalse();
    }

    @Test
    void aHostsAlwaysAskPatternAsksWhatTheRulesWouldRunAtOnce_inTheCommandThePathOrTheDirectory_andOnlyOnThatHost() {
        when(patterns.of(RuleKind.CUSTOMER, "acme")).thenReturn(List.of("app.log"));
        when(patterns.of(RuleKind.FLEET, "box-1")).thenReturn(List.of("app"));

        JsonNode inCommand = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "cat app.log")).body().path("judgement");
        assertThat(inCommand.path("verdict").asText()).isEqualTo("ask");
        assertThat(inCommand.path("reasons").findValuesAsText("source")).contains("always-ask");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("web1", "cat other.log")).body().path("judgement")
                .path("verdict").asText()).as("a read without the pattern still runs at once").isEqualTo("auto");

        JsonNode inDir = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("box", "ls")).body().path("judgement");
        assertThat(inDir.path("verdict").asText()).as("the directory ~/app holds the box's pattern").isEqualTo("ask");
        assertThat(inDir.path("reasons").get(0).path("why").asText()).contains("시작 디렉토리");

        JsonNode inPath = remote.make(MAKERS_TURN, RemoteCalls.Op.PULL, pull("web1", "app.log")).body().path("judgement");
        assertThat(inPath.path("verdict").asText()).as("a pull of the marked path").isEqualTo("ask");

        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("kept", "cat app.log")).body().path("judgement")
                .path("verdict").asText()).as("another host's pattern is not this one's").isEqualTo("auto");
    }

    @Test
    void anInternalBoxIsJudgedByTheAskListAndAnAskedCallThereNeedsAnAppThatAsksOne() {
        RemoteCalls.Answer free = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("box", "make build"));
        assertThat(free.body().path("judgement").path("verdict").asText()).as("nothing on the ask list").isEqualTo("auto");
        PcCalls.NewCall first = made();
        assertThat(first.server()).isEqualTo("fleet");
        assertThat(first.target()).isEqualTo("box-1");
        assertThat(first.requires()).containsExactly("remote");
    }

    @Test
    void anAskedInternalBoxCallRequiresAnAppThatAsksOne() {
        remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("box", "rm -rf build"));

        PcCalls.NewCall call = made();
        assertThat(call.unasked()).isFalse();
        assertThat(call.requires()).containsExactly("remote", "ask-fleet");
        assertThat(call.askKinds()).containsExactly("delete");
        assertThat(call.judgement().toString()).as("the app's contract has no kind").doesNotContain("kind");
    }

    @Test
    void aCommandThatNamesSlotsOrRunsSudoIsAlwaysAskedWithThatReasonFirst() {
        ObjectNode slots = exec("box", "ls $API_KEY");
        slots.putArray("secrets").add("API_KEY").add("API_KEY");
        JsonNode slotted = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, slots).body().path("judgement");
        assertThat(slotted.path("verdict").asText()).isEqualTo("ask");
        assertThat(slotted.path("reasons").get(0).path("why").asText()).contains("비밀값 칸(API_KEY)");
        PcCalls.NewCall call = made();
        assertThat(call.requires()).containsExactly("remote", "secret", "ask-fleet");
        assertThat(call.askKinds()).startsWith("secret-slot");
        assertThat(call.arguments().path("secrets").toString()).isEqualTo("[\"API_KEY\"]");

        JsonNode sudo = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("box", "uptime; sudo ls")).body().path("judgement");
        assertThat(sudo.path("verdict").asText()).isEqualTo("ask");
        assertThat(sudo.path("reasons").get(0).path("part").asText()).isEqualTo("sudo");
    }

    @Test
    void onADomainWhoseAccountQuringKeepsACallIsMadeAsOnAnyCustomerDomainButASlotIsRefusedInWords() {
        ObjectNode slots = exec("kept", "ls $API_KEY");
        slots.putArray("secrets").add("API_KEY");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, slots).body().path("refused").asText()).contains("비밀값 칸을 쓸 수 없어");
        verify(calls, never()).create(any(), any());

        RemoteCalls.Answer plain = remote.make(MAKERS_TURN, RemoteCalls.Op.EXEC, exec("kept", "ls"));
        assertThat(plain.status()).isEqualTo(200);
        PcCalls.NewCall call = made();
        assertThat(call.server()).isEqualTo("ship");
        assertThat(call.target()).isEqualTo("kept");
        assertThat(call.unasked()).as("a read runs at once there too").isTrue();
        assertThat(call.requires()).containsExactly("remote");
    }

    private static ObjectNode pull(String alias, String path) {
        return JsonMappers.DEFAULT.createObjectNode().put("alias", alias).put("path", path);
    }

    private static ObjectNode push(String alias, String path, String contentBase64) {
        return JsonMappers.DEFAULT.createObjectNode().put("alias", alias).put("path", path).put("contentBase64", contentBase64);
    }

    @Test
    void aPullIsAReadThatRunsAtOnceWithItsPathResolvedAgainstTheDirectory() {
        RemoteCalls.Answer a = remote.make(MAKERS_TURN, RemoteCalls.Op.PULL, pull("web1", "logs/../app.log"));

        assertThat(a.status()).isEqualTo(200);
        assertThat(a.body().path("status").asText()).isEqualTo("waiting");
        PcCalls.NewCall call = made();
        assertThat(call.kind()).isEqualTo("remote_pull");
        assertThat(call.server()).isEqualTo("ship");
        assertThat(call.unasked()).isTrue();
        assertThat(call.requires()).containsExactly("remote");
        assertThat(call.arguments().toString()).isEqualTo("{\"path\":\"/srv/acme/app.log\",\"dir\":\"/srv/acme\",\"alias\":\"web1\"}");
    }

    @Test
    void aPushIntoAnInternalBoxsStartDirectoryIsNotAskedAndItsBytesGoWithTheCallNotIntoItsArguments() {
        RemoteCalls.Answer a = remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("box", "~/app/run.sh", "aGVsbG8="));

        assertThat(a.body().path("status").asText()).isEqualTo("waiting");
        ArgumentCaptor<PcCalls.NewCall> made = ArgumentCaptor.forClass(PcCalls.NewCall.class);
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(calls).create(made.capture(), bytes.capture());
        assertThat(made.getValue().kind()).isEqualTo("remote_push");
        assertThat(made.getValue().unasked()).isTrue();
        assertThat(made.getValue().requires()).containsExactly("remote");
        assertThat(made.getValue().arguments().toString())
                .isEqualTo("{\"path\":\"~/app/run.sh\",\"dir\":\"~/app\",\"size\":5,\"alias\":\"box\"}");
        assertThat(new String(bytes.getValue(), StandardCharsets.UTF_8)).isEqualTo("hello");
    }

    @Test
    void aScriptPushedToAnInternalBoxIsAskedForWhatItHolds() {
        RemoteCalls.Answer a = remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("box", "~/app/run.sh", "c3VkbyByZWJvb3QK"));

        assertThat(a.body().path("status").asText()).isEqualTo("asking");
        assertThat(a.body().path("judgement").path("reasons").path(0).path("part").asText()).isEqualTo("sudo reboot");
    }

    @Test
    void aPushThatMayChangeALoginAndEveryPushOnACustomersServerIsAsked() {
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("box", "~/app/.ssh/authorized_keys", "aGVsbG8=")).body().path("status").asText())
                .isEqualTo("asking");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("web1", "/srv/acme/a.txt", "aGVsbG8=")).body().path("status").asText())
                .isEqualTo("asking");
    }

    @Test
    void aPathOutsideTheDirectoryOneThatNamesNoFileAndAFileThatIsNotBase64OrOver20MbAreRefusedBeforeAnyCall() {
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PULL, pull("web1", "../etc/passwd")).body().path("refused").asText())
                .contains("시작 디렉토리 /srv/acme 밖이라");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PULL, pull("web1", "/etc/passwd")).body().path("refused").asText())
                .contains("밖이라");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PULL, pull("box", "~root/x")).body().path("refused").asText())
                .contains("다른 사용자의 홈(~root)");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("web1", "up/", "aGVsbG8=")).body().path("refused").asText())
                .contains("파일 경로가 아니에요");
        assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("web1", "a.txt", "not base64!")).body().path("refused").asText())
                .isEqualTo(RemoteCalls.badFile());
        String over = "A".repeat(PcCalls.base64Length(PcCalls.FILE_MAX_BYTES + 1));
        RemoteCalls.Answer big = remote.make(MAKERS_TURN, RemoteCalls.Op.PUSH, push("web1", "a.txt", over));
        assertThat(big.status()).isEqualTo(403);
        assertThat(big.body().path("refused").asText()).isEqualTo(RemoteCalls.bigFile());
        verify(calls, never()).create(any(), any());
    }

    @Test
    void aFileIsMovedOnlyWhileThisInstanceHoldsTheMakersLinkAndSaysSoOtherwise() {
        when(links.isReachable("maker")).thenReturn(false);

        for (RemoteCalls.Op op : List.of(RemoteCalls.Op.PULL, RemoteCalls.Op.PUSH)) {
            RemoteCalls.Answer a = remote.make(MAKERS_TURN, op, push("web1", "a.txt", "aGVsbG8="));
            assertThat(a.status()).isEqualTo(403);
            assertThat(a.body().path("refused").asText()).contains("이 서버 인스턴스에 연결돼 있지 않아").contains("다른 인스턴스");
        }
        verify(calls, never()).create(any(), any());
    }

    @Test
    void aPulledFileGoesToTheSandboxOnceAndIsAFailureWhereThisInstanceDoesNotHoldIt() {
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode().put("ok", true).put("stdout", "5 bytes를 가져왔어요.").put("bytes", 5);
        when(calls.collect("0123abcd", "s1")).thenReturn(Optional.of(new PcCalls.Own("0123abcd", "ship", "remote_pull", "done", true, null,
                null, result, null)));
        when(calls.takePulled("0123abcd")).thenReturn(Optional.of("hello".getBytes(StandardCharsets.UTF_8)), Optional.empty());

        JsonNode first = remote.answer(MAKERS_TURN, "0123abcd").orElseThrow();
        assertThat(first.path("status").asText()).isEqualTo("done");
        assertThat(first.path("contentBase64").asText()).isEqualTo("aGVsbG8=");

        JsonNode again = remote.answer(MAKERS_TURN, "0123abcd").orElseThrow();
        assertThat(again.path("status").asText()).isEqualTo("failed");
        assertThat(again.has("contentBase64")).isFalse();
        assertThat(again.path("error").asText()).isEqualTo(RemoteCalls.pulledElsewhere());
    }

    @Test
    void aSecretRequestCarriesTheNameTheAgentsWordsAndThePrefixAndIsAlwaysAsked() {
        RemoteCalls.Answer a = remote.make(MAKERS_TURN, RemoteCalls.Op.SECRET,
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", " 외부 API 키 ").put("startsWith", "sk-"));

        assertThat(a.body().path("status").asText()).isEqualTo("asking");
        PcCalls.NewCall call = made();
        assertThat(call.kind()).isEqualTo("secret_request");
        assertThat(call.requires()).containsExactly("secret");
        assertThat(call.arguments().toString()).isEqualTo("{\"name\":\"API_KEY\",\"about\":\"외부 API 키\",\"startsWith\":\"sk-\"}");

        for (ObjectNode bad : List.of(JsonMappers.DEFAULT.createObjectNode().put("name", "api").put("about", "x"),
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", ""),
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", "two\nlines"),
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", "x".repeat(501)),
                JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", "x").put("startsWith", "y".repeat(65)))) {
            assertThat(remote.make(MAKERS_TURN, RemoteCalls.Op.SECRET, bad).status()).as(bad.toString()).isEqualTo(403);
        }
    }

    @Test
    void theSandboxReadsTheCallInTheContractsWordsAndASecretsOutcomeNeverCarriesTheValue() {
        ObjectNode judgement = JsonMappers.DEFAULT.createObjectNode().put("verdict", "ask");
        ObjectNode result = JsonMappers.DEFAULT.createObjectNode().put("ok", true).put("exitCode", 3).put("stdout", "out").put("stderr", "err")
                .put("cut", 12);
        assertThat(RemoteCalls.view(new PcCalls.Own("a1", "ship", "remote_exec", "pending", false, null, judgement, null, null))
                .path("status").asText()).isEqualTo("asking");
        assertThat(RemoteCalls.view(new PcCalls.Own("a1", "ship", "remote_exec", "pending", true, null, judgement, null, null))
                .path("status").asText()).isEqualTo("waiting");
        assertThat(RemoteCalls.view(new PcCalls.Own("a1", "ship", "remote_exec", "approved", true, null, judgement, null, null))
                .path("status").asText()).isEqualTo("running");
        JsonNode done = RemoteCalls.view(new PcCalls.Own("a1", "ship", "remote_exec", "done", true, null, judgement, result, null));
        assertThat(done.path("exitCode").asInt()).isEqualTo(3);
        assertThat(done.path("stdout").asText()).isEqualTo("out");
        assertThat(done.path("stderr").asText()).isEqualTo("err");
        assertThat(done.path("cut").asInt()).isEqualTo(12);
        assertThat(RemoteCalls.view(new PcCalls.Own("a1", "ship", "remote_exec", "rejected", false, null, judgement, null, "운영 중이에요"))
                .path("reason").asText()).isEqualTo("운영 중이에요");

        ObjectNode args = JsonMappers.DEFAULT.createObjectNode().put("name", "API_KEY").put("about", "x").put("startsWith", "sk-");
        ObjectNode kept = JsonMappers.DEFAULT.createObjectNode().put("ok", true).put("length", 40).put("startsWithOk", false);
        JsonNode secret = RemoteCalls.view(new PcCalls.Own("a2", "ship", "secret_request", "done", false, args, judgement, kept, null));
        assertThat(secret.path("stdout").asText()).contains("API_KEY에 값을 넣었어요 (40자)").contains("'sk-'로 시작하지 않아요")
                .contains("ssh --secret API_KEY");
    }
}
