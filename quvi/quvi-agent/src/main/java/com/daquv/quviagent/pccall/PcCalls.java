package com.daquv.quviagent.pccall;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.allowance.Allowances;
import com.daquv.quviagent.allowance.Scope;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.nativeapp.LinkUse;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.commandrule.AskKind;
import com.daquv.quviagent.commandrule.CommandJudgement;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * PC call 의 대기열(SHL-C11–C14) — 등록한 서버가 만든 호출을 만든 사람의 앱이 보고 결정하고 답한다. quring 은 호출이 무엇을 하는지 읽지 않고 종류를
 * 모른다: 대기열·한 번의 결정·기한·상한·기록만 쥔다.
 *
 * <p>계약: 호출은 대화를 만든 사람의 것이고 그 사람의 앱만 보고 결정하고 답한다. 상태는 {@code pending → approved → done|failed} 또는 {@code pending →
 * rejected|expired} 이고 단계마다 조건부 갱신 한 번이라 두 장치가 둘 다 결정하지 못한다. 결정은 10분, 승인한 뒤의 결과는 30분을 기다린다. 결과의 글은
 * 16KB(머리와 꼬리)까지만 만든 쪽에 간다 — quring 자신의 원격 서버 호출은 stdout·stderr 를 저마다 16KB 까지 둔다. 감사 줄에는 사람·대화·서버·
 * 종류·상태만 싣는다 — 인자와 출력은 싣지 않는다.
 *
 * <p>quring 자신의 종류({@link #OWN_KINDS})는 quring 이 샌드박스의 명령으로만 만든다 — 등록한 서버가 만드는 길은 그 종류를 받지 않는다. 등록한
 * 서버의 종류 가운데 반입({@link #SHIP_SEND})만은 고객사 도메인 위의 것이라 그 도메인을 쓸 수 있는가를 원격 서버 호출처럼 묻는다. 그
 * 파일 호출이 싣는 파일은 받은 프로세스의 scratch({@link PcCallFiles})에만 있다 — 다른 인스턴스는 그 파일을 모른다.
 */
@Slf4j
@Service
public class PcCalls implements LinkUse {

    static final String PENDING = "pending";
    static final String APPROVED = "approved";
    static final String REJECTED = "rejected";
    static final String DONE = "done";
    static final String FAILED = "failed";
    static final String EXPIRED = "expired";

    private static String noLonger() {
        return Words.say("call.rememberEnded");
    }

    static final String TEXT = "pc_call";
    static final String ARGUMENTS = "arguments";
    static final String JUDGEMENT = "judgement";
    static final String RESULT = "result";
    static final String REFUSAL = "refusal";
    static final String FLAG = "flag";
    static final String SHIP_ERROR = "ship_error";

    static final Duration WAIT = Duration.ofMinutes(10);
    static final Duration RESULT_WAIT = Duration.ofMinutes(30);
    /** 만들어서 끝나기까지 — 늦어도 이때는 {@link #expire} 가 끝낸다. */
    static final Duration WHOLE_WAIT = WAIT.plus(RESULT_WAIT).plusMinutes(1);
    /** 승인된 뒤 {@link #RESULT_WAIT} 안에 결과가 오지 않은 호출의 결과(RD-I12). */
    static final String NO_RESULT =
            "{\"ok\":false,\"error\":\"no result arrived — whether the command ran is unknown\",\"cut\":0,\"noResult\":true}";
    static final String FLEET = "fleet";
    /** 명령의 출력을 다른 쓰기가 받아 쓸 수 있는 시간 — 카드의 결정을 기다리는 동안에도 다시 읽는다. */
    static final Duration OUTPUT_FRESH = Duration.ofHours(1);
    // 끝난 결과를 샌드박스의 명령이 거두기를 기다리는 시간 — 정책이 아니라 정리에 묶인 한도다. 명령은 1초마다 묻고 곧바로 거두므로 이것은 도중의
    // 물음과 셸 도구의 끝만 넘기면 된다. 정리가 30초마다 돌아 알림은 끝난 뒤 60–90초에 닿는다(q-play 의 COLLECT_WAIT_MS).
    static final Duration COLLECT_WAIT = Duration.ofSeconds(60);
    static final int MAX_ARGUMENT_BYTES = 64 * 1024;
    // 원격 명령의 상한은 글자 수로 문(RemoteCalls)이 말한다 — JSON 은 한 글자를 6바이트까지 늘리므로(제어 문자) 65,536자가 모두 그래도
    // 들어가게 둔다. 좁히면 문을 지난 명령이 길이라는 말 없이 거절된다.
    static final int MAX_COMMAND_ARGUMENT_BYTES = 512 * 1024;
    static final int MAX_JUDGEMENT_BYTES = 16 * 1024;
    static final int MAX_WORDS_CHARS = 500;
    static final int RESULT_TEXT_BYTES = 16 * 1024;
    private static final int STDERR_SHARE_BYTES = 4 * 1024;
    // 명령을 돌린 쪽의 표시 — 앱의 capture.ts 와 KeptSsh 의 HeadTail, sudo 명령이면 KeptSsh 의 Capture 가 쓴다.
    private static final Pattern RUNNER_CUT = Pattern.compile("\\n…\\[(\\d{1,18}) bytes (?:cut|not kept)]…\\n");
    // 앱의 말이라 아는 것만 기록에 남긴다.
    private static final Set<String> DID = Set.of("saved", "created", "beside", "changed", "stands", "not-saved", "opened",
            "moved", "deleted", "restored", "held", "drive", "no-bin", "gone");
    private static final Pattern KIND = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,31}");
    private static final Pattern CAPABILITY = Pattern.compile("[a-z0-9][a-z0-9-]{0,23}");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    public static final String REMOTE_EXEC = "remote_exec";
    public static final String REMOTE_PULL = "remote_pull";
    public static final String REMOTE_PUSH = "remote_push";
    public static final String SECRET_REQUEST = "secret_request";
    /** A file a remote server call carries, either way — 20 MB, the same as a chat attachment. */
    public static final int FILE_MAX_BYTES = 20 * 1024 * 1024;
    /** How long a pulled file nobody collected waits after its call ended (RD-A15). */
    static final Duration FILE_KEEP = Duration.ofMinutes(30);
    /** 사람의 PC 가 프로그램을 폴더 밖에 묶어 둘 수 있는지의 점검(PCF-C7). */
    public static final String PC_HOLD_CHECK = "pc_hold_check";
    /** PC 의 파일을 이름·자리·때로 찾는다 — 내용은 오지 않는다. */
    public static final String PC_FILE_FIND = "pc_file_find";
    /** PC 파일 하나의 내용을 대화로 가져온다. */
    public static final String PC_FILE_READ = "pc_file_read";
    /** 사람에게 PC 의 자리를 열어 달라고 청한다 — 무엇을 권할지는 앱이 고른다(PCF-I20). */
    public static final String PC_PLACE_ASK = "pc_place_ask";
    /** 여러 PC 파일을 읽기 전에 PC 에서 살피고 창 하나로 묻는다(PCF-I6). */
    public static final String PC_FILE_CHECK = "pc_file_check";
    /** 열어 둔 자리를 거둔다 — 묻지 않는다. */
    public static final String PC_GRANT_WITHDRAW = "pc_grant_withdraw";
    /** PC 의 폴더나 파일을 막은 목록에 더한다. */
    public static final String PC_FILE_BLOCK = "pc_file_block";
    /** 막은 목록을 앱의 창으로 띄운다 — 목록은 이 서버로 오지 않는다. */
    public static final String PC_FILE_LISTS = "pc_file_lists";
    /** 작업 공간의 파일을 PC 의 그 파일 자리에 둔다 — 읽은 뒤 바뀌지 않았을 때만(PCF-I11). */
    public static final String PC_FILE_SAVE = "pc_file_save";
    /** 작업 공간의 파일로 PC 에 새 파일을 만든다. */
    public static final String PC_FILE_CREATE = "pc_file_create";
    /** 저장하기 전의 내용으로 되돌린다 — 그 판은 PC 에만 있다(PCF-I10). */
    public static final String PC_FILE_UNDO = "pc_file_undo";
    /** PC 의 프로그램으로 파일을 연다. */
    public static final String PC_FILE_OPEN = "pc_file_open";
    /** PC 의 파일을 다른 자리나 이름으로 옮긴다 — 다른 파일 위로는 옮기지 않는다. */
    public static final String PC_FILE_MOVE = "pc_file_move";
    /** PC 의 파일을 휴지통에 넣는다 — 완전히 지우는 종류는 없다(PCF-I9). */
    public static final String PC_FILE_DELETE = "pc_file_delete";
    /** 이 대화가 휴지통에 넣은 파일을 꺼낸다(PCF-I10). */
    public static final String PC_FILE_UNDELETE = "pc_file_undelete";
    /** PC 의 카메라들의 이름 — 카메라를 켜지 않는다. */
    public static final String PC_CAMERA_LIST = "pc_camera_list";
    /** PC 의 카메라로 사진 한 장을 찍는다. 돌리라는 말이 있으면 돌린 뒤에 찍는다. */
    public static final String PC_CAMERA_PHOTO = "pc_camera_photo";
    /** 파일 말고 PC 의 것 하나의 허용을 거둔다 — 어느 종류든 이것 하나이고, 묻지 않는다. */
    public static final String PC_USE_WITHDRAW = "pc_use_withdraw";
    /** PC 의 화면이나 창 하나를 본다. */
    public static final String PC_LOOK = "pc_look";
    /** PC 의 마우스와 키보드를 쓴다 — 끝난 뒤의 화면이 함께 온다. */
    public static final String PC_ACT = "pc_act";
    private static final Set<String> PC_HANDS = Set.of(PC_LOOK, PC_ACT);
    /** PC 의 셸에서 명령 하나를 실행한다 — 오래 걸리면 도는 채로 답하고, 이 호출의 id 가 그 명령의 이름이다(PCU-C4). */
    public static final String PC_SHELL_RUN = "pc_shell_run";
    /** 도는 명령이 어떻게 됐는지 본다. */
    public static final String PC_SHELL_LOOK = "pc_shell_look";
    /** 도는 명령을 멈춘다. */
    public static final String PC_SHELL_STOP = "pc_shell_stop";
    /** 명령줄의 허용으로 PC 의 파일 하나나 명령의 출력 전부를 가져온다. */
    public static final String PC_SHELL_FETCH = "pc_shell_fetch";
    private static final Set<String> SHELL = Set.of(PC_SHELL_RUN, PC_SHELL_LOOK, PC_SHELL_STOP, PC_SHELL_FETCH);
    /** 파일 말고 PC 의 것을 허용으로 쓰는 종류. */
    private static final Set<String> BY_A_THING = Set.of(PC_CAMERA_PHOTO, PC_LOOK, PC_ACT, PC_SHELL_RUN, PC_SHELL_LOOK, PC_SHELL_STOP,
            PC_SHELL_FETCH);
    /** 내용이 조각으로 오는 종류. */
    private static final Set<String> IN_PARTS = Set.of(PC_FILE_READ, PC_SHELL_FETCH);
    /** 끝나며 파일의 지문을 말하는 종류. */
    private static final Set<String> TELL_CONTENT = Set.of(PC_FILE_READ, PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO);
    private static final Set<String> CHANGE = Set.of(PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO);
    /** PC 의 파일과 그 밖의 것의 종류 — 도구 하나가 만들고 그 끝을 기다린다(PCF-C2). */
    static final Set<String> PC_FILES = Set.of(PC_PLACE_ASK, PC_FILE_FIND, PC_FILE_CHECK, PC_FILE_READ, PC_GRANT_WITHDRAW,
            PC_FILE_BLOCK, PC_FILE_LISTS, PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO, PC_FILE_OPEN,
            PC_FILE_MOVE, PC_FILE_DELETE, PC_FILE_UNDELETE, PC_CAMERA_LIST, PC_CAMERA_PHOTO, PC_USE_WITHDRAW,
            PC_SHELL_RUN, PC_SHELL_LOOK, PC_SHELL_STOP, PC_SHELL_FETCH, PC_LOOK, PC_ACT);
    /** quring 자신의 종류 — 대화의 원격 서버와 비밀값 칸(RD-I33), PC 의 점검, PC 의 파일과 카메라와 명령과 화면·마우스·키보드. */
    public static final Set<String> OWN_KINDS = Set.of(REMOTE_EXEC, REMOTE_PULL, REMOTE_PUSH, SECRET_REQUEST, PC_HOLD_CHECK,
            PC_PLACE_ASK, PC_FILE_FIND, PC_FILE_CHECK, PC_FILE_READ, PC_GRANT_WITHDRAW, PC_FILE_BLOCK, PC_FILE_LISTS,
            PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO, PC_FILE_OPEN,
            PC_FILE_MOVE, PC_FILE_DELETE, PC_FILE_UNDELETE, PC_CAMERA_LIST, PC_CAMERA_PHOTO, PC_USE_WITHDRAW,
            PC_SHELL_RUN, PC_SHELL_LOOK, PC_SHELL_STOP, PC_SHELL_FETCH, PC_LOOK, PC_ACT);
    /** 사람이 연 자리나 허용한 것이 있어야 도는 종류 — 그것이 허용이다(BND-C1). */
    private static final Set<String> BY_A_PLACE = Set.of(PC_FILE_READ, PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO, PC_FILE_OPEN,
            PC_FILE_MOVE, PC_FILE_DELETE, PC_FILE_UNDELETE, PC_CAMERA_PHOTO, PC_SHELL_RUN, PC_SHELL_FETCH, PC_LOOK, PC_ACT);
    /** {@link #OWN_KINDS} 가운데 서버가 없는 것 — 사람 자신의 PC 에서 끝난다. */
    static final Set<String> ON_THE_PC = Set.of(SECRET_REQUEST, PC_HOLD_CHECK, PC_PLACE_ASK, PC_FILE_FIND, PC_FILE_CHECK, PC_FILE_READ,
            PC_GRANT_WITHDRAW, PC_FILE_BLOCK, PC_FILE_LISTS, PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO, PC_FILE_OPEN,
            PC_FILE_MOVE, PC_FILE_DELETE, PC_FILE_UNDELETE, PC_CAMERA_LIST, PC_CAMERA_PHOTO, PC_USE_WITHDRAW,
            PC_SHELL_RUN, PC_SHELL_LOOK, PC_SHELL_STOP, PC_SHELL_FETCH, PC_LOOK, PC_ACT);
    /** 앱은 이어져 있는 동안 30초마다 기다리는 호출을 읽는다(SHL-C14) — 세 번 거르면 그 앱의 말로 치지 않는다. */
    static final Duration CAPS_KEEP = Duration.ofSeconds(90);
    /**
     * 반입 — 등록한 서버(배포자의 패키저)가 만들고 고객사 도메인의 대상 디렉토리로 패키지를 보내는 호출(RD-I34). quring 이 읽는 등록한 서버의 종류는
     * 이것 하나다: 그 도메인을 사람이 쓸 수 있는가를 묻고, 앱이 읽을 도메인의 대상을 싣고, 패키지를 대신 읽어 앱에 건넨다.
     */
    public static final String SHIP_SEND = "ship_send";
    /** {@link PcCallUses}·{@link PcCallTargets} 가 고객사 도메인을 부르는 이름. */
    public static final String SHIP = "ship";
    /** 반입의 단계 — 끝 단계 둘이 서면 더는 바뀌지 않는다. */
    public static final List<String> SHIP_STAGES = List.of("DOWNLOADING", "DOWNLOADED", "UPLOADING", "VERIFYING", "DONE", "FAILED");
    static final int SHIP_ERROR_CHARS = 2000;

    /**
     * 만든 서버가 보내는 호출. {@code unasked} 는 만든 쪽이 "묻지 않고 실행"이라 판정했다는 것이다 — 앱이 한 번 더 판정한다. {@code askKinds}:
     * quring 자신의 규칙이 물은 이유의 종류들. 감사에 그대로 남으므로 규칙의 코드가 정한 이름만 넣는다 — 등록한 서버의 말은 넣지 않는다.
     */
    public record NewCall(String sessionId, String userId, String server, String kind, String target, JsonNode arguments,
                          boolean unasked, JsonNode judgement, List<String> requires, List<String> askKinds) {

        public NewCall(String sessionId, String userId, String server, String kind, String target, JsonNode arguments,
                       boolean unasked, JsonNode judgement, List<String> requires) {
            this(sessionId, userId, server, kind, target, arguments, unasked, judgement, requires, List.of());
        }
    }

    /** 만들기를 거절한 까닭 — 만든 쪽에 그대로 말한다. */
    public static final class Refused extends RuntimeException {
        private final int status;

        Refused(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private final QuringPcCallRepository calls;
    private final LongTexts texts;
    private final SessionOwners owners;
    private final SessionStore sessions;
    private final NativeLinks links;
    private final AuditLog audit;
    private final Clock clock;
    private final PcCallTargets targets;
    private final OutcomeTeller teller;
    private final PcCallFiles files;
    private final PcCallUses uses;
    // 사람마다, 그 사람의 앱들이 할 줄 안다고 말한 것과 그 때 — 이 프로세스에 물은 것만 안다.
    private final Map<String, Map<Set<String>, Instant>> capsSaid = new ConcurrentHashMap<>();
    // 손으로 만든 것에는 없다 — 다시 묻지 않기를 두지 않는다.
    private Allowances allowances;
    private PcGrantCopies grants;
    // 이 프로세스와, 새 턴을 여는가 — 시험이 직접 짓는 것은 혼자인 프로세스다.
    private AgentInstance self;
    private InstanceRole role;

    @Autowired
    PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
            AuditLog audit, ObjectProvider<PcCallTargets> targets, OutcomeTeller teller, PcCallFiles files,
            ObjectProvider<PcCallUses> uses, Allowances allowances, PcGrantCopies grants, AgentInstance self,
            InstanceRole role) {
        this(calls, texts, owners, sessions, links, audit, Clock.systemUTC(), targets.getIfAvailable(() -> PcCallTargets.NONE),
                teller, files, uses.getIfAvailable(() -> PcCallUses.ALL));
        keeps(allowances);
        this.grants = grants;
        standsAs(self, role);
    }

    PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
            AuditLog audit, Clock clock) {
        this(calls, texts, owners, sessions, links, audit, clock, PcCallTargets.NONE, () -> AppNotices.NONE, new PcCallFiles());
    }

    PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
            AuditLog audit, Clock clock, PcCallTargets targets) {
        this(calls, texts, owners, sessions, links, audit, clock, targets, () -> AppNotices.NONE);
    }

    PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
            AuditLog audit, Clock clock, PcCallTargets targets, Supplier<AppNotices> notices) {
        this(calls, texts, owners, sessions, links, audit, clock, targets, notices, new PcCallFiles());
    }

    PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
            AuditLog audit, Clock clock, PcCallTargets targets, Supplier<AppNotices> notices, PcCallFiles files) {
        this(calls, texts, owners, sessions, links, audit, clock, targets, notices, files, PcCallUses.ALL);
    }

    PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
            AuditLog audit, Clock clock, PcCallTargets targets, Supplier<AppNotices> notices, PcCallFiles files, PcCallUses uses) {
        this(calls, texts, owners, sessions, links, audit, clock, targets, new OutcomeTeller(calls, owners, notices, Runnable::run),
                files, uses);
    }

    private PcCalls(QuringPcCallRepository calls, LongTexts texts, SessionOwners owners, SessionStore sessions, NativeLinks links,
                    AuditLog audit, Clock clock, PcCallTargets targets, OutcomeTeller teller, PcCallFiles files, PcCallUses uses) {
        this.uses = uses;
        this.files = files;
        this.calls = calls;
        this.texts = texts;
        this.owners = owners;
        this.sessions = sessions;
        this.links = links;
        this.audit = audit;
        this.clock = clock;
        this.targets = targets;
        this.teller = teller;
    }

    void keeps(Allowances allowances) {
        this.allowances = allowances;
    }

    void standsAs(AgentInstance self, InstanceRole role) {
        this.self = self;
        this.role = role;
    }

    /** 이 호출을 받은 프로세스 — 모르는 호출이거나 받은 곳을 적기 전의 호출이면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<AgentInstance> ownerOf(String id) {
        return calls.findById(id).filter(c -> c.getOwnerInstance() != null && c.getOwnerBootId() != null)
                .map(c -> self != null && self.instanceId().equals(c.getOwnerInstance()) && self.bootId().equals(c.getOwnerBootId())
                        ? self : new AgentInstance(c.getOwnerInstance(), c.getOwnerBootId()));
    }

    /** 이 프로세스가 받은 이 사람의 호출이 아직 끝나지 않았는가 — 그동안 앱은 이 프로세스에 닿아 있어야 한다. */
    @Override
    @Transactional(readOnly = true)
    public boolean needed(String userId) {
        return self != null && calls.countOpenOf(userId, self.instanceId(), self.bootId(), now()) > 0;
    }

    /**
     * 이 프로세스가 멈추면 잃을 호출의 수 — 다른 인스턴스의 턴이 만든 것도 앱의 연결을 따라 여기 있다. 막 끝난 것은 샌드박스의 명령이 결과를 읽을
     * 때까지 센다: 가져온 파일은 이 프로세스에만 있다.
     */
    @Transactional(readOnly = true)
    public int openHere() {
        LocalDateTime now = now();
        return self == null ? 0 : (int) calls.countOpen(self.instanceId(), self.bootId(), now, OWN_KINDS, now.minus(COLLECT_WAIT));
    }

    // ---- 만드는 쪽 ----

    /** 호출을 만든다 — 대화가 아직 돌 수 있고 만든 사람의 것일 때만. 사람의 앱에 기다리는 호출이 있다고 알린다. */
    @Transactional
    public String create(NewCall c) {
        return queue(c, null);
    }

    /**
     * {@code push}: 앱이 {@code GET /relay/:id/content} 로 읽을 파일 — 이 프로세스의 scratch 에만 두고 호출이 끝나면 지운다. 두지 못하면 호출도
     * 없다(500).
     */
    @Transactional
    public String create(NewCall c, byte[] push) {
        return queue(c, push == null ? null : id -> files.put(id, PcCallFiles.Way.PUSH, push));
    }

    /** {@link #create(NewCall, byte[])} 인데 파일이 {@link #copyOf} 의 사본이다 — 호출이 그것을 가져간다. */
    @Transactional
    public String createWith(NewCall c, Path copy) {
        return queue(c, id -> files.put(id, PcCallFiles.Way.PUSH, copy));
    }

    /** 지금 내용의 사본 — 호출의 인자가 말하는 크기와 지문이 보내는 내용의 것이게. */
    Path copyOf(Path file) throws IOException {
        return files.copy(file);
    }

    private interface Keep {
        void keep(String id) throws IOException;
    }

    private String queue(NewCall c, Keep push) {
        if (c.kind() == null || !KIND.matcher(c.kind()).matches()) {
            throw new Refused(400, "kind must be 1–32 lower-case letters, digits, '_', '.' or '-'");
        }
        if (c.target() == null || c.target().isBlank() || c.target().length() > 128 || hasControl(c.target())) {
            throw new Refused(400, "target must be one line of at most 128 characters");
        }
        String arguments = c.arguments() == null ? "{}" : c.arguments().toString();
        if (c.arguments() != null && !c.arguments().isObject()) {
            throw new Refused(400, "args must be one JSON object");
        }
        int maxArguments = REMOTE_EXEC.equals(c.kind()) ? MAX_COMMAND_ARGUMENT_BYTES : MAX_ARGUMENT_BYTES;
        if (bytes(arguments) > maxArguments) {
            throw new Refused(413, "args is larger than " + maxArguments / 1024 + " KB");
        }
        String judgement = c.judgement() == null ? null : c.judgement().toString();
        if (judgement != null && bytes(judgement) > MAX_JUDGEMENT_BYTES) {
            throw new Refused(413, "judgement is larger than " + MAX_JUDGEMENT_BYTES / 1024 + " KB");
        }
        List<String> requires = c.requires() == null ? List.of() : c.requires();
        if (requires.size() > 8 || !requires.stream().allMatch(r -> r != null && CAPABILITY.matcher(r).matches())) {
            throw new Refused(400, "requires is at most 8 capability names");
        }
        Optional<SessionOwners.Standing> standing = owners.of(c.sessionId());
        if (standing.isEmpty() || standing.get().state() != SessionOwners.State.ACTIVE || standing.get().ownerId() == null
                || !standing.get().ownerId().equals(c.userId())) {
            throw new Refused(403, "this conversation cannot take a PC call from this person");
        }
        LocalDateTime now = now();
        String id = UUID.randomUUID().toString().replace("-", "");
        QuringPcCall row = new QuringPcCall(id, c.sessionId(), c.userId(), c.server(), c.kind(), c.target().strip(),
                requires.isEmpty() ? null : String.join(",", requires), c.unasked(), now, now.plus(WAIT));
        if (self != null) {
            row.ownedBy(self);
        }
        calls.save(row);
        texts.write(TEXT, id, ARGUMENTS, arguments);
        if (judgement != null) {
            texts.write(TEXT, id, JUDGEMENT, judgement);
        }
        if (push != null) {
            try {
                push.keep(id);
            } catch (IOException e) {
                files.delete(id);
                log.warn("[pc-call] the pushed file could not be kept id={}: {}", id, e.toString());
                throw new Refused(500, "the file could not be kept for the call");
            }
        }
        record(c.userId(), c.sessionId(), c.kind(), c.server(), id, "created");
        if (!c.askKinds().isEmpty()) {
            // 서버의 관리자가 걸어 둔 패턴이 묻게 했으면 조직의 한도이고, 그 밖은 명령 규칙이다.
            audit.record(line(c.userId(), c.sessionId(), c.kind(), c.server(), id, asked(c.askKinds()))
                    .because(c.askKinds().contains(AskKind.ALWAYS_ASK.wire()) ? AuditEntry.Basis.LIMIT : AuditEntry.Basis.RULE));
        }
        links.send(c.userId(), null, "{\"type\":\"pc_call_waiting\"}");
        return id;
    }

    /** 만든 서버가 자기 호출을 읽는다 — 다른 서버·다른 대화의 호출은 없는 것과 같다. */
    @Transactional(readOnly = true)
    public Optional<PcCallApi.State> state(String id, String server, String sessionId) {
        return calls.findById(id).filter(c -> c.getServerName().equals(server) && c.getSessionId().equals(sessionId)).map(c -> {
            String status = visibleStatus(c);
            return new PcCallApi.State(id, status, c.getCallKind(), c.getTarget(), resultOf(c),
                    REJECTED.equals(status) ? texts.read(TEXT, id, REFUSAL) : null, shipStage(c));
        });
    }

    private PcCallApi.ShipStage shipStage(QuringPcCall c) {
        if (!SHIP_SEND.equals(c.getCallKind()) || c.getShipStage() == null) {
            return null;
        }
        return new PcCallApi.ShipStage(c.getShipStage(), c.getShipDevice(), c.getShipReportedAt() == null ? null : iso(c.getShipReportedAt()),
                c.getShipRemoteVerified(), c.getShipSentBytes(), c.getShipResumedFrom(),
                "FAILED".equals(c.getShipStage()) ? texts.read(TEXT, c.getCallId(), SHIP_ERROR) : null);
    }

    /** quring 자신의 호출 하나가 샌드박스의 명령에 보이는 모습 — {@code result} 는 끝났을 때만, {@code refusal} 은 거절됐을 때만 있다. */
    public record Own(String id, String server, String kind, String status, boolean unasked, JsonNode arguments, JsonNode judgement,
                      JsonNode result, String refusal) {
    }

    /** 이 대화의 quring 자신의 호출 — 다른 대화의 것이나 등록한 서버가 만든 것은 없는 것과 같다. */
    @Transactional(readOnly = true)
    public Optional<Own> own(String id, String sessionId) {
        return calls.findById(id).filter(c -> c.getSessionId().equals(sessionId) && OWN_KINDS.contains(c.getCallKind())).map(c -> {
            String status = visibleStatus(c);
            boolean over = !PENDING.equals(status) && !APPROVED.equals(status);
            return new Own(id, c.getServerName(), c.getCallKind(), status, c.isRunUnasked(), readJson(texts.read(TEXT, id, ARGUMENTS)),
                    readJson(texts.read(TEXT, id, JUDGEMENT)), over ? resultOf(c) : null,
                    REJECTED.equals(status) ? texts.read(TEXT, id, REFUSAL) : null);
        });
    }

    /** 원격 서버의 명령 하나가 낸 stdout — 어느 서버의 어떤 명령이었는지는 호출의 기록이 말한다. */
    public record Output(String callId, String host, String command, String stdout) {
        @Override
        public String toString() {
            return "Output[" + callId + ", " + host + "]";
        }
    }

    /** 이 대화에서 이 사람의 원격 서버 명령이 {@link #OUTPUT_FRESH} 안에 성공으로 끝내며 낸 것 — 나중 것이 앞이다. */
    @Transactional(readOnly = true)
    public List<Output> recentOutputs(String sessionId, String userId) {
        LocalDateTime since = now().minus(OUTPUT_FRESH);
        return calls.findBySessionId(sessionId).stream()
                .filter(c -> c.getUserId().equals(userId) && REMOTE_EXEC.equals(c.getCallKind()) && DONE.equals(c.getStatus())
                        && c.getFinishedAt() != null && c.getFinishedAt().isAfter(since))
                .sorted(Comparator.comparing(QuringPcCall::getFinishedAt).reversed())
                .map(c -> new Output(c.getCallId(), c.getTarget(), readJson(texts.read(TEXT, c.getCallId(), ARGUMENTS)).path("command").asText(""),
                        resultOf(c).path("stdout").asText("")))
                .toList();
    }

    /**
     * 샌드박스의 명령이 자기 호출을 읽는다 — {@link #own} 과 같고, 끝난 것을 읽으면 거둔 것이다: 그 결과는 대화에 따로 알리지 않는다(RD-I12).
     */
    @Transactional
    public Optional<Own> collect(String id, String sessionId) {
        Optional<Own> read = own(id, sessionId);
        if (read.isPresent() && !PENDING.equals(read.get().status()) && !APPROVED.equals(read.get().status())
                && calls.collect(id, now()) > 0) {
            log.info("[pc-call] collected id={} status={}", id, read.get().status());
        }
        return read;
    }

    /** 만든 서버가 아직 끝나지 않은 자기 호출을 거둔다. */
    @Transactional
    public boolean cancel(String id, String server, String sessionId) {
        Optional<QuringPcCall> call = calls.findById(id);
        if (call.isEmpty() || calls.cancel(id, server, sessionId, now()) == 0) {
            return false;
        }
        files.delete(id);
        texts.write(TEXT, id, REFUSAL, "the call was cancelled by the server that made it");
        record(call.get().getUserId(), call.get().getSessionId(), call.get().getCallKind(), server, id, "cancelled");
        if (PC_HANDS.contains(call.get().getCallKind()) && APPROVED.equals(call.get().getStatus())) {
            // 웹이나 휴대폰에서 턴을 멈춰도 그 PC 의 손이 바로 멈춘다 — 앱에 닿지 않으면 사람의 손이 멈춘다(PCU-I8).
            links.send(call.get().getUserId(), call.get().getDevice(), "{\"type\":\"pc_call_over\",\"id\":\"" + id + "\"}");
        }
        return true;
    }

    // ---- 앱 쪽 ----

    /** 사람의 기다리는 호출 — 앱이 할 수 있는 것({@code caps})이 호출이 요구한 것을 모두 덮을 때만 보인다. */
    @Transactional(readOnly = true)
    public List<PcCallApi.Pending> pending(String userId, Set<String> caps) {
        Instant at = clock.instant();
        capsSaid.compute(userId, (person, before) -> {
            Map<Set<String>, Instant> said = new ConcurrentHashMap<>(before == null ? Map.of() : before);
            said.values().removeIf(when -> when.plus(CAPS_KEEP).isBefore(at));
            said.put(Set.copyOf(caps), at);
            return said;
        });
        List<PcCallApi.Pending> out = new ArrayList<>();
        for (QuringPcCall c : calls.findByUserIdAndStatusAndExpiresAtAfterOrderByCreatedAtAsc(userId, PENDING, now())) {
            if (c.getRequires() != null && !caps.containsAll(List.of(c.getRequires().split(",")))) {
                continue;
            }
            // 그 호스트를 더는 쓸 수 없는 사람의 앱에는 보이지 않는다(RD-I8) — closeEnded 가 닫는다.
            if (!usable(c)) {
                continue;
            }
            out.add(view(c, caps));
        }
        return out;
    }

    /**
     * 이 사람의 앱이 {@code capability} 를 할 줄 아는가 — 앱이 기다리는 호출을 읽으며 한 말이다. 비어 있으면 이 프로세스가 근래에 들은 말이 없다: 방금
     * 이어졌거나 다른 인스턴스에 묻고 있다.
     */
    public Optional<Boolean> appCan(String userId, String capability) {
        Instant since = clock.instant().minus(CAPS_KEEP);
        List<Set<String>> said = capsSaid.getOrDefault(userId, Map.of()).entrySet().stream()
                .filter(e -> !e.getValue().isBefore(since)).map(Map.Entry::getKey).toList();
        return said.isEmpty() ? Optional.empty() : Optional.of(said.stream().anyMatch(caps -> caps.contains(capability)));
    }

    /** @return 이 사람의 호출이 아니면 비어 있고, 먼저 결정됐거나 기한이 지났거나 가져가기가 거절됐으면 {@code false} */
    @Transactional
    public Optional<Boolean> decide(String id, String userId, boolean approve, String device, String reason) {
        return decision(id, userId, approve, device, reason).map(PcCallApi.Decided::ok);
    }

    /**
     * 앱의 결정. 승인은 앱이 호출을 가져가는 것이라 두 스위치를 그때 다시 묻는다(RD-I30) — 꺼졌으면 사람을 대신한 앱의 거절로 닫고, 그 까닭을
     * {@code refused} 로 답하고 대화에도 앱의 거절로 알린다.
     *
     * @return 이 사람의 호출이 아니면 비어 있다
     */
    @Transactional
    public Optional<PcCallApi.Decided> decision(String id, String userId, boolean approve, String device, String reason) {
        return decision(id, userId, approve, device, reason, false, null, false);
    }

    @Transactional
    public Optional<PcCallApi.Decided> decision(String id, String userId, boolean approve, String device, String reason, boolean remember,
                                                Boolean asked, boolean remembered) {
        return decision(id, userId, approve, device, reason, remember, asked, remembered, null);
    }

    /**
     * @param remember   사람이 승인 창에서 "다시 묻지 않기"를 골랐다
     * @param asked      앱이 사람에게 물었는가. 앱이 말하지 않았으면 null
     * @param remembered 이 PC 에서 다시 묻지 않기로 한 것이라 묻지 않았다
     * @param grants     묻지 않은 PC 파일의 호출이 딛는 열린 자리의 id. 딛는 것이 없으면 비어 있고, 앱이 말하지 않았으면 null
     */
    @Transactional
    public Optional<PcCallApi.Decided> decision(String id, String userId, boolean approve, String device, String reason, boolean remember,
                                                Boolean asked, boolean remembered, List<String> grants) {
        Optional<QuringPcCall> call = calls.findById(id).filter(c -> c.getUserId().equals(userId));
        if (call.isEmpty()) {
            return Optional.empty();
        }
        QuringPcCall c = call.get();
        String refused = !approve || !placed(c) ? null
                : SHIP_SEND.equals(c.getCallKind()) ? uses.shipRefusal(c.getTarget(), userId)
                : uses.takeUpRefusal(c.getServerName(), c.getTarget(), userId);
        if (refused != null) {
            reject(c, userId, device, refused, true, AuditEntry.Basis.LIMIT);
            return Optional.of(new PcCallApi.Decided(false, refused));
        }
        // 앱이 가져가는 사이에 거두었을 수 있다 — 거둔 것은 다음 실행부터 돌지 않는다(BND-I4).
        if (approve && remembered && allowances != null && REMOTE_EXEC.equals(c.getCallKind())
                && !allowances.standsOn(scope(c)).contains(deviceOf(device))) {
            reject(c, userId, device, noLonger(), true, AuditEntry.Basis.PERSON);
            return Optional.of(new PcCallApi.Decided(false, noLonger()));
        }
        // 명령도 클릭과 입력도 하고 나면 되돌리지 못한다 — 서버에서 끝난 허용이면 앱이 아직 몰라도 시작하지 않는다(BND-A3).
        if (approve && grants != null && BY_A_THING.contains(c.getCallKind()) && !this.grants.endedHereAmong(userId, grants).isEmpty()) {
            String ended = PC_CAMERA_PHOTO.equals(c.getCallKind()) ? Words.say("call.cameraEnded")
                    : PC_HANDS.contains(c.getCallKind()) ? Words.say("call.handsNotStarted") : shellEnded();
            reject(c, userId, device, ended, true, AuditEntry.Basis.PERSON);
            return Optional.of(new PcCallApi.Decided(false, ended));
        }
        AuditEntry.Basis basis = asked == null ? null : asked ? AuditEntry.Basis.PERSON
                : !approve ? AuditEntry.Basis.APP : remembered ? AuditEntry.Basis.ALLOWANCE : unasked(c.getCallKind(), grants);
        if (!approve) {
            return Optional.of(new PcCallApi.Decided(reject(c, userId, device, reason, false, basis)));
        }
        boolean taken = approve(c, userId, device, basis, basis == AuditEntry.Basis.ALLOWANCE && grants != null ? PcGrants.named(grants) : "");
        if (taken && remember && Boolean.TRUE.equals(asked) && allowances != null && REMOTE_EXEC.equals(c.getCallKind())) {
            allowances.give(scope(c), deviceOf(device), id);
        }
        return Optional.of(new PcCallApi.Decided(taken));
    }

    private static AuditEntry.Basis unasked(String kind, List<String> grants) {
        if (BY_A_PLACE.contains(kind)) {
            return AuditEntry.Basis.ALLOWANCE;
        }
        if (!PC_FILE_FIND.equals(kind) && !PC_FILE_CHECK.equals(kind)) {
            return AuditEntry.Basis.RULE;
        }
        // 찾기와 살피기는 열린 자리가 없어도 끝난다 — 앱이 말하지 않으면 어느 쪽인지 모른다.
        return grants == null ? null : PcGrants.named(grants).isEmpty() ? AuditEntry.Basis.RULE : AuditEntry.Basis.ALLOWANCE;
    }

    private Scope scope(QuringPcCall c) {
        JsonNode args = readJson(texts.read(TEXT, c.getCallId(), ARGUMENTS));
        return new Scope(c.getUserId(), c.getSessionId(), c.getServerName(), c.getTarget(),
                args == null ? null : args.path("dir").asText(null), args == null ? null : args.path("command").asText(null));
    }

    private boolean approve(QuringPcCall c, String userId, String device, AuditEntry.Basis basis, String ranBy) {
        LocalDateTime now = now();
        if (calls.approve(c.getCallId(), userId, deviceOf(device), now, now.plus(RESULT_WAIT)) == 0) {
            return false;
        }
        if (PC_FILES.contains(c.getCallKind())) {
            audit.record(fileLine(c, device, APPROVED + ranBy, null).because(basis));
        } else {
            audit.record(line(userId, c.getSessionId(), c.getCallKind(), c.getServerName(), c.getCallId(), APPROVED).because(basis));
        }
        return true;
    }

    private boolean reject(QuringPcCall c, String userId, String device, String reason, boolean byApp, AuditEntry.Basis basis) {
        LocalDateTime now = now();
        String id = c.getCallId();
        if (calls.reject(id, userId, deviceOf(device), now) == 0) {
            return false;
        }
        String words = reason == null || reason.isBlank() ? null : cut(reason.strip(), MAX_WORDS_CHARS);
        files.delete(id);
        texts.write(TEXT, id, REFUSAL, words == null ? "the person refused this call" : words);
        if (PC_FILES.contains(c.getCallKind())) {
            // 막혀서인지 없어서인지는 앱도 말하지 않는다(PCF-I17) — 누가 거절했는가만 남긴다.
            audit.record(refusal(fileLine(c, device, REJECTED, null), basis, byApp));
        } else {
            audit.record(refusal(line(userId, c.getSessionId(), c.getCallKind(), c.getServerName(), id, REJECTED), basis, byApp));
        }
        // 거절은 샌드박스의 명령에 돌려주면서 대화에도 곧바로 알린다 — 명령의 출력을 걸러 사람의 말을 못 볼 수 있다(RD-I12).
        tellRefusal(c, words, byApp, now);
        return true;
    }

    // 사람이 거절한 것은 답이고, 한도나 앱이 거절한 것과 거둔 허용에 걸린 것은 막힌 것이다(BND-I6).
    private static AuditEntry refusal(AuditEntry line, AuditEntry.Basis basis, boolean byApp) {
        return byApp || basis == AuditEntry.Basis.APP ? line.blockedBy(basis) : line.because(basis);
    }

    private static String deviceOf(String device) {
        return device == null || device.isBlank() ? "app" : cut(device, 128);
    }

    /** 사람이 자기 호출의 호스트를 지금 쓸 수 있는가(RD-I29, RD-I30) — 이 사람의 호출이 아니면 {@code false}. */
    @Transactional(readOnly = true)
    public boolean mayUse(String id, String userId) {
        return calls.findById(id).filter(c -> c.getUserId().equals(userId)).map(this::usable).orElse(false);
    }

    /**
     * 앱이 결과를 올려도 되는가 — 고객사 도메인의 것은 {@link #mayUse} 와 같다. 사내 박스의 결과는 그사이 스위치와 reach 가 무엇이라 하든
     * 받는다: 명령은 이미 돌았고, 기록은 그것이 한 일을 말해야 한다.
     */
    @Transactional(readOnly = true)
    public boolean mayAnswer(String id, String userId) {
        return calls.findById(id).filter(c -> c.getUserId().equals(userId))
                .map(c -> FLEET.equals(c.getServerName()) || usable(c)).orElse(false);
    }

    /** 승인한 호출이 끝났다는 앱의 말 — {@code empty}: 이 사람의 호출이 아니다. 이미 끝났거나 기한이 지났으면 {@code ok=false}. */
    @Transactional
    public Optional<PcCallApi.Resulted> result(String id, String userId, PcCallApi.Result r) {
        Optional<QuringPcCall> call = calls.findById(id).filter(c -> c.getUserId().equals(userId));
        if (call.isEmpty()) {
            return Optional.empty();
        }
        QuringPcCall c = call.get();
        boolean ok = Boolean.TRUE.equals(r.ok());
        String stdout = r.stdout();
        String error = r.error();
        // 가져온 파일은 여기서 살피고 이 프로세스의 scratch 에 둔다 — 글 저장소에는 그 크기만 간다. 호출을 끝내지 못하면 곧바로 지운다. 이미 끝난
        // 호출에 거듭 온 결과는 파일을 건드리지 않는다 — 먼저 온 결과의 파일을 지우지 않게.
        byte[] pulled = null;
        if (REMOTE_PULL.equals(c.getCallKind()) && ok && APPROVED.equals(c.getStatus())) {
            Object file = pulledFile(r.contentBase64());
            if (file instanceof byte[] bytes) {
                try {
                    files.put(id, PcCallFiles.Way.PULL, bytes);
                    pulled = bytes;
                    stdout = Words.say("call.fetched", "bytes", bytes.length);
                } catch (IOException e) {
                    log.warn("[pc-call] the pulled file could not be kept id={}: {}", id, e.toString());
                    files.delete(id);
                    ok = false;
                    stdout = null;
                    error = Words.say("call.noRoom");
                }
            } else {
                ok = false;
                error = (String) file;
            }
        }
        if (ok && grants != null && (PC_FILE_READ.equals(c.getCallKind()) || PC_FILE_FIND.equals(c.getCallKind())
                || PC_CAMERA_PHOTO.equals(c.getCallKind()) || SHELL.contains(c.getCallKind())
                || PC_HANDS.contains(c.getCallKind()))) {
            // 앱이 아직 모르는, 서버에서 끝난 자리 — 거기서 온 것은 받지 않는다(BND-A3).
            JsonNode said = readJson(stdout);
            Set<String> ended = said == null ? Set.of() : grants.endedHereAmong(userId, PcGrants.known(said));
            if (!ended.isEmpty() && PC_FILE_FIND.equals(c.getCallKind())) {
                stdout = PcGrants.without(said, ended).toString();
            } else if (!ended.isEmpty()) {
                ok = false;
                stdout = null;
                error = PC_CAMERA_PHOTO.equals(c.getCallKind()) ? Words.say("call.cameraEnded")
                        : SHELL.contains(c.getCallKind()) ? shellEnded()
                        : PC_HANDS.contains(c.getCallKind()) ? Words.say("call.handsEnded") : placeEnded();
            }
        }
        Integer read = null;
        if (PC_HANDS.contains(c.getCallKind()) && ok && APPROVED.equals(c.getStatus())
                && pulledFile(r.contentBase64()) instanceof byte[] picture && isPng(picture)) {
            // 그림이 남지 않아도 한 일은 한 일이다 — 도구가 그림이 없다고 말한다.
            try {
                files.put(id, PcCallFiles.Way.PULL, picture);
                pulled = picture;
                read = picture.length;
            } catch (IOException e) {
                log.warn("[pc-call] the picture could not be kept id={}: {}", id, e.toString());
                files.delete(id);
            }
        }
        if (PC_CAMERA_PHOTO.equals(c.getCallKind()) && ok && APPROVED.equals(c.getStatus())) {
            Object file = pulledFile(r.contentBase64());
            if (file instanceof byte[] bytes && isJpeg(bytes)) {
                try {
                    files.put(id, PcCallFiles.Way.PULL, bytes);
                    pulled = bytes;
                    read = bytes.length;
                } catch (IOException e) {
                    log.warn("[pc-call] the picture could not be kept id={}: {}", id, e.toString());
                    files.delete(id);
                    error = Words.say("call.noRoom");
                }
            } else {
                error = file instanceof String why ? why : Words.say("call.fileUnreadable");
            }
            if (pulled == null) {
                ok = false;
                stdout = null;
            }
        }
        if (PC_CAMERA_PHOTO.equals(c.getCallKind()) && !ok && error != null) {
            // 사진은 받지 않아도, 멈추지 않은 카메라는 말한다.
            JsonNode came = readJson(r.stdout());
            if (came != null && came.path("motor").path("notStopped").asBoolean()) {
                error += " " + Words.say("call.cameraNotStopped");
            }
        }
        if (IN_PARTS.contains(c.getCallKind()) && APPROVED.equals(c.getStatus())) {
            if (ok && !cameWhole(id, stdout)) {
                ok = false;
                stdout = null;
                error = notWhole();
            }
            if (ok) {
                read = (int) Math.min(Integer.MAX_VALUE, sizeSaid(stdout));
            } else {
                files.delete(id);
            }
        }
        String status = ok ? DONE : FAILED;
        if (calls.finish(id, userId, status, now()) == 0) {
            if (pulled != null) {
                files.delete(id);
            }
            return Optional.of(new PcCallApi.Resulted(false, null, null));
        }
        if (REMOTE_PUSH.equals(c.getCallKind()) || CHANGE.contains(c.getCallKind())) {
            files.delete(id);
        }
        if (ok && CHANGE.contains(c.getCallKind()) && readJson(stdout) != null && readJson(stdout).path("sha256").isTextual()) {
            read = (int) Math.min(Integer.MAX_VALUE, sizeSaid(stdout));
        }
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("ok", ok);
        if (r.exitCode() != null) {
            body.put("exitCode", r.exitCode());
        }
        Capped out;
        if (SECRET_REQUEST.equals(c.getCallKind())) {
            // 비밀값 요청의 결과는 길이와 앞부분 확인뿐이다 — 앱이 실수로 실어 보낸 다른 것은 읽지도 두지도 않는다(RD-C4).
            if (r.length() != null && r.length() >= 0) {
                body.put("length", r.length());
            }
            if (r.startsWithOk() != null) {
                body.put("startsWithOk", r.startsWithOk());
            }
            out = new Capped(null, null, 0);
        } else {
            out = OWN_KINDS.contains(c.getCallKind()) ? capEach(stdout, r.stderr()) : cap(stdout, r.stderr());
        }
        if (out.stdout() != null) {
            body.put("stdout", out.stdout());
        }
        if (out.stderr() != null) {
            body.put("stderr", out.stderr());
        }
        if (error != null) {
            body.put("error", cut(error, MAX_WORDS_CHARS));
        }
        if (pulled != null && REMOTE_PULL.equals(c.getCallKind())) {
            body.put("bytes", pulled.length);
        }
        body.put("cut", out.cut());
        texts.write(TEXT, id, RESULT, body.toString());
        if (PC_FILES.contains(c.getCallKind())) {
            recordFiles(c, c.getDevice(), ok ? doneWith(c.getCallKind(), stdout) : status, read);
        } else {
            record(userId, c.getSessionId(), c.getCallKind(), c.getServerName(), id, status);
        }
        return Optional.of(new PcCallApi.Resulted(true, status, out.cut()));
    }

    // ---- PC 의 파일(PCF-C3) ----

    static String placeEnded() {
        return Words.say("call.placeEnded");
    }

    static String shellEnded() {
        return Words.say("call.shellEnded");
    }

    /** 이 대화에서 이 사람의 PC 가 가져간 명령이면 그 PC 의 이름 — 도는 명령은 그것을 시작한 PC 에만 있다. */
    @Transactional(readOnly = true)
    public Optional<String> shellRanOn(String id, String sessionId, String userId) {
        return calls.findById(id).filter(c -> c.getSessionId().equals(sessionId) && c.getUserId().equals(userId)
                && PC_SHELL_RUN.equals(c.getCallKind())).map(QuringPcCall::getDevice);
    }

    /** 아무도 끝을 기다리지 않는 호출로 만든다 — 끝나도 대화에 알리지 않는다. */
    @Transactional
    public void createUnwatched(NewCall c) {
        calls.tell(create(c), now());
    }

    private static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    static String notWhole() {
        return Words.say("call.notWhole");
    }

    /** What became of one part of a file being read from the PC. */
    public sealed interface Part {
        /** Taken; the next one starts at {@code next}. */
        record Taken(long next) implements Part {
        }

        /** Not where the file held here ends — go on from {@code next}. */
        record Elsewhere(long next) implements Part {
        }

        /** The file would pass the {@code max} bytes this read may bring. */
        record TooLarge(long max) implements Part {
        }

        /** Not an approved read of this person's. */
        record None() implements Part {
        }
    }

    /** 승인된 읽기의 한 조각을 받는다 — 이 프로세스의 scratch 에 이어 붙인다. */
    @Transactional(readOnly = true)
    public Part part(String id, String userId, long offset, byte[] bytes) throws IOException {
        Optional<QuringPcCall> call = calls.findById(id).filter(c -> c.getUserId().equals(userId) && IN_PARTS.contains(c.getCallKind())
                && APPROVED.equals(visibleStatus(c)));
        if (call.isEmpty()) {
            return new Part.None();
        }
        JsonNode max = readJson(texts.read(TEXT, id, ARGUMENTS)).path("policy").path("maxBytes");
        if (max.isNumber() && offset + bytes.length > max.asLong()) {
            return new Part.TooLarge(max.asLong());
        }
        long held = files.append(id, offset, bytes);
        return held == offset + bytes.length ? new Part.Taken(held) : new Part.Elsewhere(held);
    }

    /** What the app is given of the content a change waits with. */
    public sealed interface Content {
        /** From the asked place on; empty at the end. */
        record Here(byte[] bytes) implements Content {
        }

        /** The call is, but another process holds its content. */
        record Elsewhere() implements Content {
        }

        /** Not a change of this person's that still waits or runs. */
        record None() implements Content {
        }
    }

    /**
     * PC 에 둘 새 내용의 한 조각. 앱은 결정하기 전에도 읽는다 — 열면 실행되는 파일인지 내용으로 보아야 한다(PCF-I9). 저장을 기다리는 앱은 이것으로
     * 호출이 거두어졌는지도 안다.
     */
    @Transactional(readOnly = true)
    public Content content(String id, String userId, long offset, int most) throws IOException {
        Optional<QuringPcCall> call = calls.findById(id).filter(c -> c.getUserId().equals(userId) && CHANGE.contains(c.getCallKind())
                && List.of(PENDING, APPROVED).contains(visibleStatus(c)));
        if (call.isEmpty()) {
            return new Content.None();
        }
        if (PC_FILE_UNDO.equals(call.get().getCallKind())) {
            return new Content.Here(new byte[0]);
        }
        Optional<Path> held = files.find(id, PcCallFiles.Way.PUSH);
        if (held.isEmpty()) {
            return new Content.Elsewhere();
        }
        try (InputStream in = Files.newInputStream(held.get())) {
            in.skipNBytes(Math.min(offset, Files.size(held.get())));
            return new Content.Here(in.readNBytes(most));
        }
    }

    /**
     * 이 대화가 PC 의 이 파일에서 마지막으로 본 내용의 지문 — 읽었거나 저장한 것이다. {@code path} 는 앱이 말한 경로이거나, 이름을 말하지 않은 파일의
     * 참조다.
     */
    @Transactional(readOnly = true)
    public Optional<String> lastSeen(String sessionId, String userId, String path) {
        return told(sessionId, userId).filter(t -> path.equalsIgnoreCase(t.said().path("path").asText())
                || PC_FILE_READ.equals(t.kind()) && path.equalsIgnoreCase(readJson(texts.read(TEXT, t.id(), ARGUMENTS)).path("path").asText()))
                .map(t -> t.said().path("sha256").asText()).findFirst();
    }

    /** 이 대화의 변경이 PC 의 이 파일에 마지막으로 남긴 내용의 지문 — 그 뒤에 읽은 것은 사람이 고친 것일 수 있어 치지 않는다. */
    @Transactional(readOnly = true)
    public Optional<String> lastLeft(String sessionId, String userId, String path) {
        return told(sessionId, userId).filter(t -> CHANGE.contains(t.kind()) && path.equalsIgnoreCase(t.said().path("path").asText()))
                .map(t -> t.said().path("sha256").asText()).findFirst();
    }

    /** 이 대화의 저장이 남긴 판이 어느 파일의 것인가. */
    @Transactional(readOnly = true)
    public Optional<String> placeOf(String sessionId, String userId, String version) {
        return told(sessionId, userId).filter(t -> version.equals(t.said().path("version").asText()))
                .map(t -> t.said().path("path").asText()).findFirst();
    }

    /** 이 대화의 옮기기({@code version} 은 그 호출의 id)가 옮긴 자리 — {@code path} 에 있고 {@code from} 에 있었다. */
    @Transactional(readOnly = true)
    public Optional<Move> moveOf(String sessionId, String userId, String version) {
        return done(sessionId, userId, Set.of(PC_FILE_MOVE)).filter(t -> t.id().equals(version) && "moved".equals(t.said().path("did").asText()))
                .map(t -> new Move(t.said().path("path").asText(), t.said().path("from").asText())).findFirst();
    }

    public record Move(String path, String from) {
    }

    /** {@code version} 이 이 대화가 휴지통에 넣은 파일의 것인가. */
    @Transactional(readOnly = true)
    public boolean deleted(String sessionId, String userId, String version) {
        return done(sessionId, userId, Set.of(PC_FILE_DELETE)).anyMatch(t -> version.equals(t.said().path("deleted").asText()));
    }

    private record Told(String id, String kind, JsonNode said) {
    }

    // 나중 것이 앞이다. 저장하지 않고 끝난 것은 지문을 말하지 않는다.
    private Stream<Told> told(String sessionId, String userId) {
        return done(sessionId, userId, TELL_CONTENT).filter(t -> t.said().path("sha256").isTextual());
    }

    private Stream<Told> done(String sessionId, String userId, Set<String> kinds) {
        return calls.findBySessionId(sessionId).stream()
                .filter(c -> c.getUserId().equals(userId) && kinds.contains(c.getCallKind()) && DONE.equals(c.getStatus())
                        && c.getFinishedAt() != null)
                .sorted(Comparator.comparing(QuringPcCall::getFinishedAt).reversed())
                .map(c -> new Told(c.getCallId(), c.getCallKind(), readJson(resultOf(c).path("stdout").asText(""))))
                .filter(t -> t.said() != null);
    }

    /** 다 받은 파일 — 빈 파일은 조각이 없어 여기에도 없다. 옮긴 뒤 {@link #dropFile} 로 지운다. */
    public Optional<Path> readFile(String id) {
        return files.find(id, PcCallFiles.Way.PULL);
    }

    public void dropFile(String id) {
        files.delete(id);
    }

    /** 사람이 앱의 창에서 막은 목록을 바꿨다 — 대화도 호출도 없는 기록 한 줄이다(PCF-C6). */
    public void listChanged(String userId, String act, int count, String device) {
        audit.record(new AuditEntry(Instant.now(clock), null, null, userId, AuditEntry.Action.PC_CALL,
                cut("pc-file-list:" + act + ":" + deviceOf(device), 64), null, "done:places:" + count, null, null));
    }

    /** 이 가운데 이 사람의 살아 있는 대화가 아닌 것 — 남의 것과 없는 것을 가르지 않는다. */
    @Transactional(readOnly = true)
    public List<String> gone(String userId, List<String> conversations) {
        return conversations.stream().distinct().filter(id -> owners.of(id)
                .filter(s -> s.state() == SessionOwners.State.ACTIVE && userId.equals(s.ownerId())).isEmpty()).toList();
    }

    /** 대화에서 거뒀거나 배포의 한도가 끝낸 이 사람의 PC 자리 — 앱이 듣고 자기 것도 끝낸다(BND-A3). */
    public List<String> withdrawnGrants(String userId) {
        return grants == null ? List.of() : grants.endedHere(userId);
    }

    /** {@link PcGrantCopies#withdrawIn} */
    public int withdrawGrants(String userId, String sessionId, PcThing thing) {
        return grants == null ? 0 : grants.withdrawIn(userId, sessionId, thing);
    }

    /** {@link PcGrantCopies#devicesIn} */
    public List<String> grantDevices(String userId, String sessionId, PcThing thing) {
        return grants == null ? List.of() : grants.devicesIn(userId, sessionId, thing);
    }

    /** 사람이 앱의 창에서 자리를 열었거나 그 허용이 끝났다 — 이 사람의 대화가 아닌 id 는 적지 않는다. */
    @Transactional
    public void grantChanged(String userId, PcCallApi.GrantChanged g) {
        String conversation = g.conversation() != null && owners.of(g.conversation()).map(SessionOwners.Standing::ownerId)
                .filter(userId::equals).isPresent() ? g.conversation() : null;
        audit.record(new AuditEntry(Instant.now(clock), conversation, null, userId, AuditEntry.Action.PC_CALL,
                cut("pc-file-grant:" + g.act() + ":" + deviceOf(g.device()), 64), null,
                g.id() + ":" + g.scope() + ":" + (g.changes() ? "changes" : "read") + (g.why() == null ? "" : ":" + g.why()), null, null));
        if (grants != null) {
            grants.heard(userId, g, conversation, deviceOf(g.device()));
        }
    }

    private boolean cameWhole(String id, String stdout) {
        JsonNode said = readJson(stdout);
        if (said == null || !said.path("sha256").isTextual()) {
            return false;
        }
        Optional<Path> held = files.find(id, PcCallFiles.Way.PULL);
        try {
            long size = held.isPresent() ? Files.size(held.get()) : 0;
            return size == said.path("size").asLong(-1) && said.path("sha256").asText()
                    .equalsIgnoreCase(held.isPresent() ? PcCallFiles.sha256(held.get()) : EMPTY_SHA256);
        } catch (IOException e) {
            log.warn("[pc-call] the read file could not be checked id={}: {}", id, e.toString());
            return false;
        }
    }

    private static long sizeSaid(String stdout) {
        return readJson(stdout).path("size").asLong();
    }

    private static String doneWith(String kind, String stdout) {
        JsonNode said = readJson(stdout);
        return switch (kind) {
            case PC_FILE_READ, PC_SHELL_FETCH -> "done:files:1" + PcGrants.ranBy(said);
            case PC_FILE_FIND -> "done:files:" + (said == null ? 0 : said.path("files").size()) + PcGrants.ranBy(said);
            case PC_PLACE_ASK -> "done:places:" + (said == null ? 0 : said.path("granted").size()) + PcGrants.ranBy(said);
            case PC_FILE_CHECK -> said == null ? DONE : "done:readable:" + said.path("readable").size() + ":left:"
                    + said.path("left").asInt() + ":failed:" + said.path("failed").asInt();
            case PC_FILE_SAVE, PC_FILE_CREATE, PC_FILE_UNDO, PC_FILE_OPEN, PC_FILE_MOVE, PC_FILE_DELETE, PC_FILE_UNDELETE -> said == null ? DONE
                    : "done:" + (DID.contains(said.path("did").asText()) ? said.path("did").asText() : "unknown") + PcGrants.ranBy(said);
            case PC_SHELL_RUN, PC_SHELL_LOOK, PC_SHELL_STOP -> said == null ? DONE : (said.path("running").asBoolean() ? "done:running"
                    : said.path("exitCode").isInt() ? "done:exit:" + said.path("exitCode").asInt() : "done:no-exit") + PcGrants.ranBy(said);
            case PC_CAMERA_PHOTO -> "done:photo" + PcGrants.ranBy(said);
            case PC_LOOK -> "done:look" + PcGrants.ranBy(said);
            case PC_ACT -> "done:act:" + (said == null ? 0 : said.path("done").asInt()) + PcGrants.ranBy(said);
            case PC_CAMERA_LIST -> "done:cameras:" + (said == null ? 0 : said.path("cameras").size());
            case PC_GRANT_WITHDRAW, PC_USE_WITHDRAW -> said == null ? DONE : "done:withdrawn:" + said.path("withdrawn").asInt();
            default -> DONE;
        };
    }

    // 사람·PC·대화·한 일·파일 수와 크기 — 경로와 이름은 싣지 않는다(PCF-C6). 자리의 이름이 없는 호출이라 그 자리에 PC 의 이름이 선다.
    private void recordFiles(QuringPcCall c, String device, String code, Integer bytes) {
        audit.record(fileLine(c, device, code, bytes));
    }

    private AuditEntry fileLine(QuringPcCall c, String device, String code, Integer bytes) {
        return new AuditEntry(Instant.now(clock), c.getSessionId(), null, c.getUserId(), AuditEntry.Action.PC_CALL,
                cut("pc-call:" + c.getCallKind() + ":" + deviceOf(device), 64), null, code, null, bytes, null, null, c.getCallId());
    }

    /** quring 이 실행을 맡은 호출 하나 — 승인됐고 아직 시작하지 않은 원격 서버 호출. */
    public record ToRun(String id, String server, String kind, String target, JsonNode arguments) {
    }

    /** 이 사람의 승인된, 아직 시작하지 않은 원격 서버 호출 — 아니면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<ToRun> toRun(String id, String userId) {
        return calls.findById(id).filter(c -> c.getUserId().equals(userId) && placed(c) && APPROVED.equals(visibleStatus(c))
                && c.getStartedAt() == null).map(c -> new ToRun(id, c.getServerName(), c.getCallKind(), c.getTarget(),
                readJson(texts.read(TEXT, id, ARGUMENTS))));
    }

    /**
     * 승인된 호출의 실행을 맡는다 — 다른 무엇을 묻기 전에. 두 장치·두 인스턴스가 함께 청해도 하나만 {@code true} 를 받는다: 고객 서버에서 두 번 돈
     * 호출은 되돌릴 수 없다(RD-I31).
     */
    @Transactional
    public boolean claimRun(String id, String userId) {
        if (calls.claimRun(id, userId, now()) == 0) {
            return false;
        }
        log.info("[pc-call] run claimed id={}", id);
        return true;
    }

    // ---- 반입(RD-I34) ----

    /** 사람의 승인된 반입 하나 — 그 인자와 만든 서버. */
    public record ShipCall(String id, String server, String userId, String domain, JsonNode arguments) {
    }

    /** 이 사람의 승인된, 아직 결과를 기다리는 반입 — 아니면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<ShipCall> approvedShip(String id, String userId) {
        return calls.findById(id).filter(c -> c.getUserId().equals(userId) && SHIP_SEND.equals(c.getCallKind())
                && APPROVED.equals(visibleStatus(c))).map(c -> new ShipCall(id, c.getServerName(), userId, c.getTarget(),
                readJson(texts.read(TEXT, id, ARGUMENTS))));
    }

    /** What {@link #report} did. */
    public enum Reported {
        TAKEN, NOT_FOUND, SETTLED, BAD
    }

    /**
     * 반입의 한 단계를 둔다 — 승인된 적이 있는 이 사람의 반입에만, 끝 단계가 서기 전까지. 호출이 결과를 기다리다 닫힌 뒤에도 받는다: 받아 둔 패키지를
     * 나중에(VPN 을 켠 채) 보낸 보고는 quring 에 닿을 때 온다. {@code UPLOADING} 은 새 업로드라 보낸 바이트를 다시 센다.
     */
    @Transactional
    public Reported report(String id, String userId, PcCallApi.ShipReport r) {
        Optional<QuringPcCall> call = calls.findById(id).filter(c -> c.getUserId().equals(userId) && SHIP_SEND.equals(c.getCallKind()));
        if (call.isEmpty()) {
            return Reported.NOT_FOUND;
        }
        if (r == null || r.stage() == null || !SHIP_STAGES.contains(r.stage()) || r.device() == null || r.device().isBlank()
                || r.device().length() > 128 || negative(r.sentBytes()) || negative(r.resumedFrom())) {
            return Reported.BAD;
        }
        if (calls.report(id, userId, r.stage(), r.device().strip(), now()) == 0) {
            return call.get().getDecidedAt() == null || !Set.of(APPROVED, DONE, FAILED).contains(call.get().getStatus())
                    ? Reported.NOT_FOUND : Reported.SETTLED;
        }
        if (r.remoteVerified() != null) {
            calls.verified(id, r.remoteVerified());
        }
        if ("UPLOADING".equals(r.stage()) || r.sentBytes() != null || r.resumedFrom() != null) {
            QuringPcCall c = call.get();
            boolean fresh = "UPLOADING".equals(r.stage());
            calls.uploaded(id, r.sentBytes() != null ? r.sentBytes() : fresh ? null : c.getShipSentBytes(),
                    r.resumedFrom() != null ? r.resumedFrom() : fresh ? null : c.getShipResumedFrom());
        }
        if ("FAILED".equals(r.stage()) && r.error() != null && !r.error().isBlank()) {
            texts.write(TEXT, id, SHIP_ERROR, cut(r.error().strip(), SHIP_ERROR_CHARS));
        }
        log.info("[pc-call] ship report id={} stage={}", id, r.stage());
        return Reported.TAKEN;
    }

    /** quring 이 올리는 업로드가 보낸 바이트 — 실패해도 업로드는 계속된다. */
    @Transactional
    public void progress(String id, long sent) {
        calls.progress(id, sent);
    }

    private static boolean negative(Long n) {
        return n != null && n < 0;
    }

    /** 바로 실행된 호출을 사람이 "물어봤어야 해요" 로 표시한다 — 한 번만. */
    @Transactional
    public boolean flag(String id, String userId, String note) {
        Optional<QuringPcCall> call = calls.findById(id).filter(c -> c.getUserId().equals(userId));
        if (call.isEmpty() || calls.flag(id, userId, now()) == 0) {
            return false;
        }
        if (note != null && !note.isBlank()) {
            texts.write(TEXT, id, FLAG, cut(note.strip(), MAX_WORDS_CHARS));
        }
        QuringPcCall c = call.get();
        record(userId, c.getSessionId(), c.getCallKind(), c.getServerName(), id, "flagged");
        return true;
    }

    /** 이 사람의 호출이 맞는지 — 앱의 길이 남의 호출에 404 로 답하게. */
    @Transactional(readOnly = true)
    public boolean isOf(String id, String userId) {
        return calls.findById(id).filter(c -> c.getUserId().equals(userId)).isPresent();
    }

    /** [지금 모두 중지] — 사람의 기다리는 호출을 모두 거절한다. @return 거절한 수 */
    @Transactional
    public int refuseWaiting(String userId, String words) {
        int refused = 0;
        LocalDateTime now = now();
        for (String id : calls.waitingOf(userId)) {
            if (calls.refuseWaiting(id, now) > 0) {
                files.delete(id);
                texts.write(TEXT, id, REFUSAL, words);
                calls.findById(id).ifPresent(c -> {
                    audit.record(line(userId, c.getSessionId(), c.getCallKind(), c.getServerName(), id, REJECTED)
                            .because(AuditEntry.Basis.PERSON));
                    tellRefusal(c, OutcomeNotices.stopped(), true, now);
                });
                refused++;
            }
        }
        return refused;
    }

    /** 사람이 서버를 더는 쓸 수 없게 된 기다리는 호출을 닫는다 — 앱에는 보이지 않아 앱의 결정으로는 닫히지 않는다. @return 닫은 수 */
    @Scheduled(initialDelayString = "${quvi.agent.pc-call.sweep-ms:30000}", fixedDelayString = "${quvi.agent.pc-call.sweep-ms:30000}")
    @Transactional
    public int closeEnded() {
        // 닫은 것은 대화에 알리고, 알림은 턴을 연다.
        if (role != null && !role.opensTurns()) {
            return 0;
        }
        LocalDateTime now = now();
        int closed = 0;
        for (QuringPcCall c : calls.findByStatusAndExpiresAtAfter(PENDING, now)) {
            if (closeEnded(c, now)) {
                closed++;
            }
        }
        return closed;
    }

    /** 이 사람의 기다리는 호출 하나를, 그 서버를 더는 쓸 수 없으면 닫는다. */
    @Transactional
    public void closeEnded(String id, String userId) {
        LocalDateTime now = now();
        calls.findById(id).filter(c -> c.getUserId().equals(userId) && PENDING.equals(visibleStatus(c)))
                .ifPresent(c -> closeEnded(c, now));
    }

    private boolean closeEnded(QuringPcCall c, LocalDateTime now) {
        String why = placed(c) ? uses.useEnded(placeKind(c), c.getTarget(), c.getUserId()) : null;
        String id = c.getCallId();
        if (why == null || calls.refuseWaiting(id, now) == 0) {
            return false;
        }
        files.delete(id);
        texts.write(TEXT, id, REFUSAL, why);
        audit.record(line(c.getUserId(), c.getSessionId(), c.getCallKind(), c.getServerName(), id, REJECTED).blockedBy(AuditEntry.Basis.LIMIT));
        tellRefusal(c, why, true, now);
        return true;
    }

    /** 대화를 지울 때 그 대화의 호출과 글을 지운다. */
    @Transactional
    public void forgetSession(String sessionId) {
        for (QuringPcCall c : calls.findBySessionId(sessionId)) {
            files.delete(c.getCallId());
            texts.delete(TEXT, c.getCallId());
            calls.deleteById(c.getCallId());
        }
    }

    /** What {@link #pushContent} found. */
    public sealed interface PushContent {
        /** Not a {@code remote_push} of this person's that waits for their answer or was approved. */
        record None() implements PushContent {
        }

        /** The call is, but this process holds no file for it: it was made on another instance, or before a restart. */
        record Elsewhere() implements PushContent {
        }

        record Here(Path file) implements PushContent {
        }
    }

    /** The app reads it before the decision too: it judges what a script holds before it writes one unasked (RD-I3c). */
    @Transactional(readOnly = true)
    public PushContent pushContent(String id, String userId) {
        Optional<QuringPcCall> call = calls.findById(id)
                .filter(c -> c.getUserId().equals(userId) && REMOTE_PUSH.equals(c.getCallKind())
                        && List.of(PENDING, APPROVED).contains(visibleStatus(c)));
        if (call.isEmpty()) {
            return new PushContent.None();
        }
        return files.find(id, PcCallFiles.Way.PUSH).<PushContent>map(PushContent.Here::new).orElseGet(PushContent.Elsewhere::new);
    }

    /**
     * 가져온 파일을 샌드박스의 명령에 건넨다 — 건넨 파일은 지운다. 이 프로세스가 쥐지 않았거나, 결과를 이미 대화에 알린 호출이면 비어 있다: 알린 글이
     * "파일은 샌드박스에 들어가지 않았다"고 했으므로 그 뒤의 읽기에는 건네지 않고 지운다(RD-A15). {@link #collect} 뒤에 부른다 — 거둔 호출은 더는
     * 알려지지 않는다.
     */
    @Transactional(readOnly = true)
    public Optional<byte[]> takePulled(String id) {
        if (calls.findById(id).map(c -> c.getToldAt() != null).orElse(true)) {
            files.delete(id);
            return Optional.empty();
        }
        return files.take(id, PcCallFiles.Way.PULL);
    }

    /**
     * 남은 파일을 지운다 — 보낼 파일은 호출이 끝나면, 가져온 파일은 결과를 대화에 알렸거나 아무도 받아 가지 않은 채 호출이 끝난 지 {@link #FILE_KEEP}
     * 이 지나면, 호출이 없어졌으면 곧바로.
     */
    @Scheduled(initialDelayString = "${quvi.agent.pc-call.sweep-ms:30000}", fixedDelayString = "${quvi.agent.pc-call.sweep-ms:30000}")
    @Transactional(readOnly = true)
    public int sweepFiles() {
        int removed = 0;
        LocalDateTime now = now();
        for (PcCallFiles.Held h : files.held()) {
            Optional<QuringPcCall> call = calls.findById(h.callId());
            boolean gone = call.isEmpty();
            if (!gone) {
                QuringPcCall c = call.get();
                String status = visibleStatus(c);
                boolean over = !PENDING.equals(status) && !APPROVED.equals(status);
                LocalDateTime ended = c.getFinishedAt() != null ? c.getFinishedAt() : c.getExpiresAt();
                // 알리는 정리는 파일을 쥐지 않은 인스턴스에서도 이길 수 있다 — 쥔 인스턴스는 여기서 알림을 보고 지운다.
                gone = h.way() == PcCallFiles.Way.PUSH ? over
                        : over && (c.getToldAt() != null || !ended.plus(FILE_KEEP).isAfter(now));
            }
            if (gone) {
                files.delete(h.callId());
                removed++;
            }
        }
        return removed;
    }

    private static boolean isPng(byte[] bytes) {
        return bytes.length > 4 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
    }

    private static boolean isJpeg(byte[] bytes) {
        return bytes.length > 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
    }

    /** 앱이 보낸 가져온 파일 — 그 바이트({@code byte[]}), 또는 받지 않은 까닭({@code String}, quring 의 말). */
    static Object pulledFile(String raw) {
        if (raw == null) {
            return Words.say("call.appSentNoFile");
        }
        // base64 의 네 글자가 세 바이트다 — 그보다 긴 글은 상한 안일 수 없어 풀지 않는다.
        if (raw.length() > base64Length(FILE_MAX_BYTES)) {
            return Words.say("call.fetchedTooBig", "max", FILE_MAX_BYTES);
        }
        byte[] bytes = decodeBase64(raw);
        if (bytes == null) {
            return Words.say("call.fileUnreadable");
        }
        if (bytes.length > FILE_MAX_BYTES) {
            return Words.say("call.fetchedTooBig", "max", FILE_MAX_BYTES);
        }
        return bytes;
    }

    /** The length of the padded base64 of {@code bytes} bytes. */
    public static int base64Length(int bytes) {
        return (bytes + 2) / 3 * 4;
    }

    /** Padded standard base64 decoded, or null when it is not that. */
    public static byte[] decodeBase64(String raw) {
        if (raw.length() % 4 != 0) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---- 기한 ----

    /**
     * 기한이 지난 호출을 끝낸다 — 결정을 기다리다 지난 것은 {@code expired}(실행되지 않았다), 승인된 뒤 결과를 기다리다 지난 것은
     * {@code failed}(실행됐는지 모른다, {@link #NO_RESULT}).
     */
    @Scheduled(initialDelayString = "${quvi.agent.pc-call.sweep-ms:30000}", fixedDelayString = "${quvi.agent.pc-call.sweep-ms:30000}")
    @Transactional
    public int expire() {
        int ended = 0;
        LocalDateTime now = now();
        for (String id : calls.dueBy(now)) {
            String code;
            if (calls.expire(id, now) > 0) {
                code = EXPIRED;
            } else if (calls.closeUnanswered(id, now) > 0) {
                texts.write(TEXT, id, RESULT, NO_RESULT);
                code = FAILED;
            } else {
                continue;
            }
            calls.findById(id).ifPresent(c -> record(c.getUserId(), c.getSessionId(), c.getCallKind(), c.getServerName(), id, code));
            ended++;
        }
        // 알림은 턴을 연다.
        if (role == null || role.opensTurns()) {
            tellUncollected(now);
        }
        return ended;
    }

    // ---- 대화에 알리기(RD-I12) ----

    // 끝난 지 COLLECT_WAIT 가 지나도록 샌드박스의 명령이 거두지 않은 결과를 대화에 알린다. 인스턴스마다 도는 정리라 조건부 갱신에 이긴 쪽만 알린다.
    private void tellUncollected(LocalDateTime now) {
        for (String id : calls.untold(now.minus(COLLECT_WAIT), OWN_KINDS)) {
            if (calls.tellUncollected(id, now) == 0) {
                continue;
            }
            files.delete(id);
            calls.findById(id).ifPresent(c -> {
                log.info("[pc-call] not collected, told id={} kind={} status={}", id, c.getCallKind(), c.getStatus());
                JsonNode args = readJson(texts.read(TEXT, id, ARGUMENTS));
                teller.tellAfterCommit(c, () -> OutcomeNotices.notice(c, args,
                        OutcomeNotices.uncollected(c, args, readJson(texts.read(TEXT, id, RESULT)), texts.read(TEXT, id, REFUSAL))));
            });
        }
    }

    private void tellRefusal(QuringPcCall c, String reason, boolean byApp, LocalDateTime now) {
        // PC 파일의 거절은 기다리는 도구가 돌려준다 — 도구가 없어졌으면 거두지 않은 결과로 알려진다.
        if (!OWN_KINDS.contains(c.getCallKind()) || PC_FILES.contains(c.getCallKind()) || calls.tell(c.getCallId(), now) == 0) {
            return;
        }
        JsonNode args = readJson(texts.read(TEXT, c.getCallId(), ARGUMENTS));
        teller.tellAfterCommit(c, () -> OutcomeNotices.notice(c, args,
                OutcomeNotices.refusedNow(c, reason, byApp)));
    }

    // ---- 돕는 것 ----

    // 다시 묻지 않기로 묻지 않는 호출은 그것이 선 PC 에만 그렇게 보인다 — 다른 PC 의 앱은 자기 것이 끝난 줄 모를 수 있어, 거기서는 묻게 한다(BND-A3).
    // 자기 PC 를 말하지 않는 앱의 것은 가져갈 때 가른다.
    private boolean unaskedFor(QuringPcCall c, JsonNode judgement, Set<String> caps) {
        if (!c.isRunUnasked() || allowances == null || !REMOTE_EXEC.equals(c.getCallKind()) || judgement == null
                || !CommandJudgement.AutoBecause.REMEMBERED.wire().equals(judgement.path("autoBecause").asText())
                || caps.stream().noneMatch(cap -> cap.startsWith(PcShellTool.DEVICE_CAPABILITY))) {
            return c.isRunUnasked();
        }
        return allowances.standsOn(scope(c)).stream().map(PcShellTool::deviceCapability).anyMatch(caps::contains);
    }

    private PcCallApi.Pending view(QuringPcCall c, Set<String> caps) {
        String title = sessions.find(c.getSessionId(), c.getUserId()).map(SessionStore.SessionInfo::title).orElse(null);
        JsonNode args = readJson(texts.read(TEXT, c.getCallId(), ARGUMENTS));
        JsonNode judgement = readJson(texts.read(TEXT, c.getCallId(), JUDGEMENT));
        // quring 자신의 종류: 비밀값 요청과 PC 의 점검은 서버가 없고(domain 이 빈다), 고객사 도메인의 호출에는 그 도메인의 지금 대상과 인증을 싣는다 — 앱이
        // 자기 고정값과 맞대 본다. 사내 박스의 주소는 앱의 것(그 사람의 reach 행)이지 호출의 것이 아니다.
        // 반입은 고객사 도메인 위의 것이라 그 대상과 인증을 싣고, 패키지를 읽을 주소는 빼고 보인다 — 앱은 패키지를 quring 에서만 읽는다.
        boolean own = OWN_KINDS.contains(c.getCallKind());
        boolean ship = SHIP_SEND.equals(c.getCallKind());
        String domain = ON_THE_PC.contains(c.getCallKind()) ? "" : c.getTarget();
        PcCallTargets.Target place = ship ? targets.of(SHIP, domain) : own && !domain.isEmpty() ? targets.of(c.getServerName(), domain) : null;
        if (ship) {
            args = ShipSendArgs.forApp(args);
        }
        return new PcCallApi.Pending(c.getCallId(), c.getServerName(), domain, c.getCallKind(),
                args == null ? JsonMappers.DEFAULT.createObjectNode() : args,
                new PcCallApi.Conversation(c.getSessionId(), title), iso(c.getCreatedAt()), iso(c.getExpiresAt()),
                unaskedFor(c, judgement, caps),
                judgement, place == null ? null : place.target(), place == null ? null : place.auth(),
                role != null && role.shared() ? c.getOwnerInstance() : null,
                allowances != null && REMOTE_EXEC.equals(c.getCallKind()) ? allowances.offered() : null);
    }

    // 기한이 지났는데 아직 쓸어 내지 못한 줄도 만든 쪽에는 끝난 것으로 보인다.
    private String visibleStatus(QuringPcCall c) {
        if (c.getExpiresAt().isAfter(now())) {
            return c.getStatus();
        }
        return PENDING.equals(c.getStatus()) ? EXPIRED : APPROVED.equals(c.getStatus()) ? FAILED : c.getStatus();
    }

    // 결과를 기다리다 지났는데 아직 쓸어 내지 못한 줄은 정리가 쓸 결과로 보인다.
    private JsonNode resultOf(QuringPcCall c) {
        String text = texts.read(TEXT, c.getCallId(), RESULT);
        if (text == null && APPROVED.equals(c.getStatus()) && FAILED.equals(visibleStatus(c))) {
            text = NO_RESULT;
        }
        return readJson(text);
    }

    // 원격 서버 호출과 반입은 서버(도메인이나 박스) 위의 것이다 — 비밀값 요청은 서버가 없고, 등록한 서버의 다른 호출은 quring 이 그 자리를 모른다.
    private static boolean placed(QuringPcCall c) {
        return (OWN_KINDS.contains(c.getCallKind()) && !ON_THE_PC.contains(c.getCallKind())) || SHIP_SEND.equals(c.getCallKind());
    }

    private boolean usable(QuringPcCall c) {
        if (!placed(c)) {
            return true;
        }
        return uses.mayUse(placeKind(c), c.getTarget(), c.getUserId());
    }

    // 반입의 서버 이름은 만든 서버의 것이다 — 그 자리는 고객사 도메인이다.
    private static String placeKind(QuringPcCall c) {
        return SHIP_SEND.equals(c.getCallKind()) ? SHIP : c.getServerName();
    }

    private static JsonNode readJson(String text) {
        if (text == null) {
            return null;
        }
        try {
            return JsonMappers.DEFAULT.readTree(text);
        } catch (IOException e) {
            return null;
        }
    }

    // 감사의 code 는 64자다 — 넘치면 뒤의 종류를 빼고 more 로 끝낸다. 이름이 중간에서 잘리면 다른 종류로 세어진다.
    static String asked(List<String> kinds) {
        String all = "asked:" + String.join(".", kinds);
        if (all.length() <= 64) {
            return all;
        }
        return all.substring(0, all.lastIndexOf('.', 64 - ".more".length())) + ".more";
    }

    private void record(String userId, String sessionId, String kind, String server, String callId, String code) {
        audit.record(line(userId, sessionId, kind, server, callId, code));
    }

    private AuditEntry line(String userId, String sessionId, String kind, String server, String callId, String code) {
        return new AuditEntry(Instant.now(clock), sessionId, null, userId, AuditEntry.Action.PC_CALL,
                "pc-call:" + kind + ":" + server, null, code, null, null, null, null, callId);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static String iso(LocalDateTime utc) {
        return utc.atOffset(ZoneOffset.UTC).format(ISO);
    }

    private static boolean hasControl(String text) {
        return text.chars().anyMatch(Character::isISOControl);
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    record Capped(String stdout, String stderr, int cut) {
    }

    // 줄인 글과 그 가운데에서 빠진 바이트 수.
    private record Trimmed(String text, long cut) {
    }

    /**
     * 결과의 글을 16KB 안으로 줄인다 — 머리와 꼬리를 남기고 가운데를 뺀다. 표준 오류에는 4KB 몫을 먼저 주고 남은 것을 표준 출력이 쓴다(한쪽이
     * 짧으면 다른 쪽이 그만큼 더 쓴다). 뺀 바이트 수는 {@code cut} 이다 — 명령을 돌린 쪽이 먼저 뺀 것도 든다.
     */
    static Capped cap(String stdout, String stderr) {
        int errBytes = stderr == null ? 0 : bytes(stderr);
        int outBytes = stdout == null ? 0 : bytes(stdout);
        int errBudget = Math.min(errBytes, STDERR_SHARE_BYTES);
        int outBudget = Math.min(outBytes, RESULT_TEXT_BYTES - errBudget);
        errBudget = Math.min(errBytes, RESULT_TEXT_BYTES - outBudget);
        return capped(headAndTail(stdout, outBudget), headAndTail(stderr, errBudget));
    }

    /** quring 자신의 원격 호출 — stdout 과 stderr 를 저마다 16KB(머리와 꼬리)까지 둔다(RD-A20). */
    static Capped capEach(String stdout, String stderr) {
        return capped(headAndTail(stdout, RESULT_TEXT_BYTES), headAndTail(stderr, RESULT_TEXT_BYTES));
    }

    private static Capped capped(Trimmed out, Trimmed err) {
        return new Capped(out.text(), err.text(), (int) Math.min(Integer.MAX_VALUE, out.cut() + err.cut()));
    }

    private static Trimmed headAndTail(String text, int budget) {
        byte[] all = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        if (all.length <= budget) {
            return new Trimmed(text, 0);
        }
        int room = Math.max(0, budget - bytes(cutMarker(Long.MAX_VALUE)));
        int head = room / 2;
        int tail = room - head;
        long cut = all.length - room + cutBefore(new String(all, head, all.length - room, StandardCharsets.UTF_8));
        String first = new String(all, 0, head, StandardCharsets.UTF_8).replace("�", "");
        String last = new String(all, all.length - tail, tail, StandardCharsets.UTF_8).replace("�", "");
        return new Trimmed(first + cutMarker(cut) + last, cut);
    }

    private static String cutMarker(long cut) {
        return "\n… " + cut + " bytes cut …\n";
    }

    // 명령을 돌린 쪽이 이미 가운데를 뺐으면 그 표시가 여기서 빠지는 글에 있다 — 표시 대신 그것이 말한 크기를 센다. 그 표시는 머리와 꼬리의
    // 사이에 있으므로, 명령의 출력에 같은 꼴의 줄이 또 있으면 한가운데에 가장 가까운 것이다.
    private static long cutBefore(String dropped) {
        long before = 0;
        int nearest = Integer.MAX_VALUE;
        for (Matcher m = RUNNER_CUT.matcher(dropped); m.find(); ) {
            int away = Math.abs(m.start() + m.end() - dropped.length());
            if (away < nearest) {
                nearest = away;
                before = Long.parseLong(m.group(1)) - bytes(m.group());
            }
        }
        return before;
    }
}
