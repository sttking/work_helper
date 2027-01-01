package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.config.bootstrap.SeedManifest.PromptEntry;
import com.daquv.quvi.config.bootstrap.SeedManifest.ResponseFormatEntry;
import com.daquv.quvi.config.bootstrap.SeedManifest.ToolEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.migration.boot.ContextScopeMigration;
import com.daquv.quvi.migration.boot.CustomContextNodesBackfill;
import com.daquv.quvi.migration.boot.CustomContextScopeMigration;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.WiringVersioning;
import com.daquv.quvi.service.sl.branch.MainReverted;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 부팅 시 제품 표준값(Prompt/Tool/ResponseFormat)을 각 Universe 에 맞춘다.
 *
 * <p><b>제품 소유 행은 덮어쓰고, 운영자 행은 건드리지 않는다</b>({@link SeedOwnership}). tool·response format 은
 * manifest 에 있는 이름이, prompt 는 description 이 {@code seed} 로 시작하는 행이 제품 소유다. 그 행은 없으면
 * 넣고, 내용이 manifest 와 다르면 manifest 로 되돌린다 — handler·parser 코드와 같은 릴리스에 묶인 값이라 낡으면
 * curation 이 아니라 고장이다. 배포마다 다른 지시는 운영자 행(예약어 아닌 description 의 prompt)이나 custom
 * context 의 몫이다.
 *
 * <p>custom context는 여기서 심지 않는다 — 소유자가 채우는 공간이라 제품이 넣을 것이 없다.
 * 배포마다 갈리는 능력의 지시는 `docs/context_examples/` 에 예시로 두고, 그것을 쓰는 배포의 운영자가 옮긴다.
 *
 * <p><b>main 은 새 커밋을 만들어 거기서 고친다</b> — 살아 있는 스냅샷을 고치지 않는다. 바꿀 것이 없으면 커밋도
 * 만들지 않으므로 정상 재기동에서 늘어나는 커밋은 0 이고, 릴리스가 표준값을 바꾼 부팅에서만 한 칸 전진한다.
 * 덮어쓰기 전 값은 직전 main 커밋에 남는다.
 *
 * <p><b>살아 있는 Branch 도 맞춘다</b> — 안 그러면 그 Branch 에서 도는 agent 가 merge 전까지 옛 도구 설명을 읽는다.
 * Branch 는 커밋 없이 직접 고친다. 제품 소유 행은 Branch 에서도 운영자가 못 고치므로 fork 지점과 비교하지 않고
 * 표준값으로 맞춘다 — 비교하면 지난 기동이 맞춰 둔 값이 fork 지점과 달라 사람의 편집으로 보이고, 그 Branch 는
 * 다음 표준값을 영영 못 받는다.
 *
 * <p><b>예약어 이전 이름의 표준 prompt</b>(description {@code system}·{@code user}·{@code default} …)는 본문이
 * 그 이름으로 심겼던 표준값의 어느 판과 같을 때만 {@code seed} 이름으로 옮기고 node 배선도 따라 옮긴다
 * ({@link SeedPromptHistory}). 다르면 운영자가 고친 것이라 운영자 행으로 남기고, 표준값은 {@code seed} 이름으로
 * 따로 넣는다(node 는 계속 운영자 행을 가리킨다). 살아 있는 Branch 가 그 옛 행을 고쳐 두었으면 옮기기를 미룬다 —
 * 옮기면 node 가 표준값을 가리켜 그 Branch 의 편집이 실행에서 빠진다.
 *
 * <p><b>개명한 도구는 옮긴다</b> — manifest 의 {@code formerNames} 에 적힌 옛 이름의 행은 새 이름으로 바꾸고, 그 Universe 의
 * node 배선도 새 이름으로 고친다. 핸들러는 새 이름만 받는다.
 *
 * <p><b>실행할 코드가 없는 도구 행은 내린다</b> — manifest 에도 없고 핸들러도 없는 {@code quvi_tool} 행(은퇴한
 * 표준 도구, 또는 운영자가 만들었지만 아무것도 실행하지 않는 행)은 비활성으로 바꾸고 node 배선에서 뗀다. MCP 도구는
 * 이 표에 행이 없어 대상이 아니다. manifest 에서 빠진 {@code seed} 이름의 prompt 도 내린다.
 *
 * <p>prompt·response format 의 agentTypes 는 행이 아니라 Universe 단위 저장소({@link ContextScopeService})에
 * 이름이 없을 때만 심는다 — 운영자가 정하는 분류라 덮어쓰지 않는다. {@link ContextScopeMigration} 이 먼저 돌아야
 * 옛 행의 태그가 릴리스 기본값에 덮이지 않는다.
 *
 * <p>끄는 스위치는 없다 — 제품 소유 행은 코드와 같은 릴리스에 묶인 계약이라 맞추지 않으면 고장이고, 배포가 다르게
 * 쓸 자리는 운영자 행과 custom context 에 따로 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeedLoader implements ApplicationRunner {

    /** {@code quvi_layer_version.message} 는 VARCHAR(1000) 이고 Oracle 에선 바이트다. */
    private static final int COMMIT_MESSAGE_MAX_BYTES = 1000;
    // 맞추기의 결과를 정하는 코드 — 기동 맞추기가 부르는 것만. 빌드 시각을 쓰면 같은 코드를 다시 빌드한 이미지마다
    // 모든 Universe 를 다시 맞춘다(배포마다 수 분간 503).
    // 함정: 맞추기가 새 협력자(이관·판정 클래스)를 부르게 되면 여기 더한다 — 빠지면 그 코드만 바뀐 배포가 건너뛴다.
    private static final List<Class<?>> SYNC_CODE = List.of(
            SeedLoader.class, SeedManifest.class, SeedOwnership.class, SeedPromptHistory.class,
            SeedPromptLanguage.class, NativeToolCoverage.class, ToolName.class,
            ContextScopeService.class, ContextScopeMigration.class, CustomContextScopeMigration.class,
            CustomContextNodesBackfill.class, WiringVersioning.class, VersionSettingService.class);

    private final PromptMainRepository promptMainRepository;
    private final ToolMainRepository toolMainRepository;
    private final ResponseFormatMainRepository responseFormatMainRepository;
    private final PromptContentHelper promptContentHelper;
    private final UniverseRepository universeRepository;
    private final LayerVersionRepository versionRepository;
    private final NodeConfigRepository nodeConfigRepository;
    private final SlVersionQueryService versionQueryService;
    private final SlBranchService branchService;
    private final ContextScopeService contextScopeService;
    private final ContextScopeMigration contextScopeMigration;
    private final CustomContextScopeMigration customContextScopeMigration;
    private final CustomContextNodesBackfill customContextNodesBackfill;
    private final WiringVersioning wiringVersioning;
    private final VersionSettingService versionSettingService;
    private final ApplicationEventPublisher eventPublisher;
    private final NativeToolCoverage toolCoverage;
    private final NativeToolContractValidator contractValidator;

    private final SeedPromptLanguage promptLanguage;
    private final PlatformTransactionManager transactionManager;

    private final SeedPromptHistory history = SeedPromptHistory.load();

    // 맞추기는 요청 수신 뒤의 스레드라 거기서 던지면 로그 한 줄이다 — 고른 언어 판이 없으면 기동 자체를 막는다.
    @PostConstruct
    void requirePromptLanguage() {
        promptLanguage.requireAll(SeedManifest.promptEntries().stream().map(e -> e.file).toList());
        ProductSkills.requireEdition(promptLanguage.code());
    }

    // 맞춘 뒤의 행 검사는 요청 수신 뒤라 기동을 멈추지 못한다 — name-contract 와 manifest 의 어긋남은 맞추기가 행을
    // 넣기 전에 DB 없이 알 수 있으므로 여기서 기동을 막는다.
    @PostConstruct
    void requireToolNameContract() {
        NativeToolContractValidator.verifySeedMatchesContract();
    }

    // 옛 저장 자리의 배선·설정을 version 으로 옮기는 것은 표준값 공급이 아니라 기동 이관이다 — 요청 수신이 열리기 전에
    // 끝낸다(ApplicationRunner 는 readiness 가 트래픽을 받기 전에 돈다). 열린 뒤에 옮기면 그 사이 main 에 저장한 version
    // 설정을 이관이 이미 있는 것으로 건너뛰고 옛 값을 지워, 고객의 LLM 설정이 사라진다.
    @Override
    public void run(ApplicationArguments args) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (Long universeId : Universe.writableIds(universeRepository.findAll())) {
            try {
                tx.executeWithoutResult(status -> {
                    if (versionQueryService.findMainVersion(universeId).isPresent()) migrateLegacy(universeId);
                });
            } catch (RuntimeException e) {
                // 한 Universe 의 실패가 다른 Universe 의 이관을 막지 않는다 — 맞추기가 같은 이관을 다시 부른다.
                log.error("SeedLoader: universeId={} 기동 이관 실패", universeId, e);
            }
        }
        // 개인 소유의 빈 실릴 node 도 요청 수신 전에 채운다 — 맞추기 끝에 두면 그때까지(Universe 가 많으면 수 분) 빈 값이
        // 어디에도 안 실려, 업그레이드만으로 그 항목이 답에서 빠진다.
        try {
            customContextNodesBackfill.fillPersonal();
        } catch (RuntimeException e) {
            log.error("SeedLoader: 개인 소유 빈 실릴 node 채우기 실패 — 다음 기동이 다시 채운다", e);
        }
    }

    // 요청 수신을 연 뒤에 돈다 — 기동 이관과 달리 기다리게 할 이유가 없다. 맞추는 동안의 요청은 직전 표준값을
    // 읽을 뿐이고, main 을 옮기는 쓰기가 겹치면 advanceMain 의 조건부 retire 가 한쪽을 멈춘다. 이관 전 상태 위의
    // 쓰기처럼 되돌릴 수 없는 것을 남기지 않는다. 기다리게 하면 맞추는 내내(Universe 수십 개면 수 분) 모든 요청이 503 이다.
    @EventListener(ApplicationReadyEvent.class)
    public void startSyncAfterReady() {
        // Universe 가 없으면 스레드를 띄우지 않는다 — 막 뜬 테스트 컨텍스트가 만드는 Universe 와 겹치지 않게.
        if (universeRepository.count() == 0) {
            log.info("SeedLoader: no universe yet — nothing to seed");
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                syncAllOnBoot();
            } catch (RuntimeException e) {
                log.error("SeedLoader: 기동 맞추기 실패 — 다음 기동이 다시 맞춘다", e);
            }
        }, "seed-sync");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * 해체 중이 아닌 모든 Universe 를 표준값에 맞추고 도구 이름 계약을 검사한다. 모든 Universe 의 main 을 먼저 맞추고
     * Branch 는 그 뒤에 맞춘다. Universe 하나의 실패는 ERROR 로 남기고 다음으로 간다.
     */
    public void syncAllOnBoot() {
        List<Universe> universes = universeRepository.findAll();
        if (universes.isEmpty()) {
            // Universe 가 아직 없는 배포 — 심을 자리가 없다. 최초 Universe 생성이 그 시점에 심는다.
            log.info("SeedLoader: no universe yet — nothing to seed");
            return;
        }
        long started = System.currentTimeMillis();
        String fingerprint = fingerprint();
        // Universe 마다 끊는다 — 한 트랜잭션에 모든 Universe·Branch 를 얹으면 영속성 컨텍스트가 계속 커져 쿼리마다
        // 하는 dirty check 가 뒤로 갈수록 느려진다.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        List<Long> failed = new ArrayList<>();
        // 맞추는 동안의 요청은 새 코드로 옛 표준값을 읽는다 — 사용자의 질의가 도는 main 을 Branch 보다 먼저 끝낸다.
        // Branch 를 Universe 마다 main 에 붙여 맞추면 뒤 Universe 의 main 이 앞 Universe 들의 Branch 수만큼 늦는다.
        List<BootPlan> plans = new ArrayList<>();
        for (Long universeId : Universe.writableIds(universes)) {
            BootPlan plan = withRetry(tx, universeId, "main", () -> syncMainOnBoot(universeId, fingerprint));
            if (plan == null) failed.add(universeId);
            else plans.add(plan);
        }
        int skipped = (int) plans.stream().filter(BootPlan::skipped).count();
        log.info("SeedLoader: Universe {}개의 main 을 맞췄다 ({}개는 지난 기동과 같아 건너뜀, {}ms) — Branch 를 이어 맞춘다",
                plans.size(), skipped, System.currentTimeMillis() - started);
        for (BootPlan plan : plans) {
            if (withRetry(tx, plan.universeId(), "Branch", () -> syncBranchesOnBoot(plan, fingerprint)) == null) {
                failed.add(plan.universeId());
            }
        }
        log.info("SeedLoader: Universe {}개 중 {}개는 지난 기동과 표준값·코드·main·Branch 가 같아 건너뛰었다 ({}ms)",
                universes.size(), skipped, System.currentTimeMillis() - started);
        if (!failed.isEmpty()) {
            log.error("SeedLoader: Universe {} 를 표준값에 맞추지 못했다 — 다음 기동이 다시 맞춘다", failed);
        }
        try {
            contractValidator.verify();
        } catch (RuntimeException e) {
            log.error("SeedLoader: 도구 이름 계약이 어긋난다 — {}", e.getMessage());
        }
    }

    /**
     * revert 는 되돌린 커밋이 만들어진 릴리스의 표준값까지 main 으로 되살린다 — 다음 기동까지 두면 그동안 새 릴리스의 도구가
     * main 에 없고, 설치 흐름은 갖춘 Universe 를 표준 지시가 빠졌다며 설치 화면으로 보낸다. 기동처럼 main 만 맞춘다: revert 는
     * Branch 를 건드리지 않는다.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMainReverted(MainReverted event) {
        // AFTER_COMMIT 에는 끝난 트랜잭션의 자원이 아직 묶여 있다 — REQUIRES_NEW 가 아니면 그 트랜잭션에 얹혀 커밋되지 않는다.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // 실패해도 던지지 않는다 — revert 는 이미 커밋됐고, 다음 기동이 다시 맞춘다.
        withRetry(tx, event.universeId(), "revert 뒤 main", () -> syncMainOf(event.universeId()));
    }

    /**
     * 기동 맞추기의 첫 단계(main)가 둘째 단계(Branch)에 넘기는 것.
     *
     * @param mainVersionId 맞춘 뒤의 main — 건너뛰었거나 main 이 없으면 null
     */
    private record BootPlan(Long universeId, boolean skipped, Long mainVersionId) {}

    /** @return 두 번 다 실패하면 null */
    private <T> T withRetry(TransactionTemplate tx, Long universeId, String what, Supplier<T> work) {
        try {
            return tx.execute(status -> work.get());
        } catch (RuntimeException first) {
            // 사용자의 merge 가 같은 순간 main 을 옮기면 advanceMain 이 멈춘다 — 옮겨진 main 위에서 한 번 더 맞춘다.
            log.warn("SeedLoader: universeId={} {} 맞추기를 다시 한다 — {}", universeId, what, first.getMessage());
        }
        try {
            return tx.execute(status -> work.get());
        } catch (RuntimeException e) {
            log.error("SeedLoader: universeId={} {} 맞추기 실패", universeId, what, e);
            return null;
        }
    }

    /**
     * 지난 기동이 같은 표준값·코드로 이 Universe 를 맞춘 뒤 main 도 살아 있는 Branch 도 그대로면 건너뛴다 — 결과가
     * 같다. 제품 소유 행은 운영자가 고치지 못하므로 맞추기의 결과를 바꾸는 것은 표준값·맞추기 코드, main 의
     * 이동(merge), Branch 의 생성·상태 변화뿐이다.
     *
     * @param fingerprint {@link #fingerprint()} — null 이면 기록 없이 맞춘다
     */
    private BootPlan syncMainOnBoot(Long universeId, String fingerprint) {
        if (!writable(universeId)) return new BootPlan(universeId, false, null);
        if (fingerprint != null && bootStamp(universeId, fingerprint, liveBranches(universeId)).equals(
                universeRepository.seedBootStampOf(universeId))) {
            return new BootPlan(universeId, true, null);
        }
        long started = System.currentTimeMillis();
        Long main = syncMainOf(universeId);
        log.info("SeedLoader: universeId={} main 맞춤 {}ms", universeId, System.currentTimeMillis() - started);
        return new BootPlan(universeId, false, main);
    }

    /**
     * 건너뛴 Universe 도 Branch 의 실행할 코드가 없는 도구 행은 내린다 — Branch 로 가져오기가 꺼져 있던 은퇴 도구 행을
     * 다시 켤 수 있다.
     */
    private boolean syncBranchesOnBoot(BootPlan plan, String fingerprint) {
        Long universeId = plan.universeId();
        if (!writable(universeId)) return true;
        if (plan.skipped()) {
            retireUnhandledToolsOnBranches(universeId, liveBranches(universeId));
            return true;
        }
        if (plan.mainVersionId() == null) return true;
        long started = System.currentTimeMillis();
        BranchSync synced = syncBranchesOf(universeId, true);
        log.info("SeedLoader: universeId={} Branch 맞춤 {}ms (Branch {}개)", universeId,
                System.currentTimeMillis() - started, synced.branches().size());
        // 맞춘 것과 지금이 같을 때만 적는다. 그 사이 Branch 가 생기거나 상태가 바뀌었으면 그 Branch 는 안 맞췄을 수 있고,
        // main 이 옮겨졌으면 옮긴 main 은 이번 기동이 보지 않았다 — 적지 않고 다음 기동에 맞춘다.
        List<LayerVersion> after = liveBranches(universeId);
        boolean mainUnmoved = versionQueryService.findMainVersion(universeId)
                .map(v -> v.getVersionId().equals(plan.mainVersionId())).orElse(false);
        if (fingerprint != null && mainUnmoved && branchesKey(synced.branches()).equals(branchesKey(after))) {
            universeRepository.setSeedBootStamp(universeId, bootStamp(universeId, fingerprint, after));
        }
        return true;
    }

    // 고를 때 걸렀어도 쓰기 직전에 다시 본다 — 기동 맞추기는 수 분이 걸려 그 사이 해체가 시작될 수 있고, 해체 중인
    // Universe 에 쓴 Version·context 행은 이미 지난 단계에 남아 재실행이 끝나도 지워지지 않는다.
    private boolean writable(Long universeId) {
        return universeRepository.findById(universeId).filter(u -> !u.isDeleting()).isPresent();
    }

    // main 은 볼 것이 없다 — main 은 merge 로만 바뀌고, merge 는 main 을 움직여 다음 기동이 다시 맞춘다.
    private void retireUnhandledToolsOnBranches(Long universeId, List<LayerVersion> branches) {
        List<String> retiredAll = new ArrayList<>();
        for (LayerVersion branch : branches) {
            List<String> retired = new ArrayList<>();
            for (ToolMain row : toolMainRepository.findByVersionId(branch.getVersionId())) {
                if (row.isActive() && toolCoverage.isUnhandled(row.getToolName())) {
                    retired.add(row.getToolName());
                    row.deactivate();
                    toolMainRepository.save(row);
                }
            }
            if (retired.isEmpty()) continue;
            relinkTools(branch.getVersionId(), retired, false);
            retired.forEach(name -> retiredAll.add(branch.getBranchName() + " tool " + name));
        }
        if (retiredAll.isEmpty()) return;
        log.info("SeedLoader: universeId={} 실행할 코드가 없는 Branch 도구 행을 내렸다 — {}", universeId,
                String.join(", ", retiredAll));
        eventPublisher.publishEvent(new SemanticCacheEvents.AgentConfigChanged(
                "context seed sync (universeId=" + universeId + ")"));
    }

    // 해시로 줄인다 — 펼친 값은 살아 있는 Branch 수만큼 길어진다.
    private String bootStamp(Long universeId, String fingerprint, List<LayerVersion> liveBranches) {
        String main = versionQueryService.findMainVersion(universeId)
                .map(v -> String.valueOf(v.getVersionId())).orElse("none");
        return Hashes.sha256Hex(fingerprint + "|main=" + main + "|branches=" + branchesKey(liveBranches));
    }

    private static String branchesKey(List<LayerVersion> branches) {
        return branches.stream()
                .map(b -> b.getVersionId() + ":" + b.getStatus())
                .sorted()
                .collect(Collectors.joining(","));
    }

    /** 표준값 전체와 맞추기 코드(class 파일)의 지문. class 파일을 못 읽으면 null. */
    private String fingerprint() {
        StringBuilder seed = new StringBuilder();
        for (String location : List.of(SeedManifest.PROMPTS_MANIFEST, SeedManifest.TOOLS_MANIFEST,
                SeedManifest.RFS_MANIFEST, SeedPromptHistory.RESOURCE)) {
            seed.append(location).append('\0')
                    .append(Objects.toString(SeedManifest.readClasspath(location), "")).append('\0');
        }
        // 언어를 바꾼 기동은 표준값이 바뀐 기동이다 — 지난 기동과 같다고 건너뛰면 옛 언어 판이 남는다.
        seed.append("prompt-language").append('\0').append(promptLanguage.code()).append('\0');
        for (PromptEntry entry : SeedManifest.promptEntries()) {
            seed.append(entry.file).append('\0').append(Objects.toString(promptBody(entry), "")).append('\0');
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(seed.toString().getBytes(StandardCharsets.UTF_8));
            for (Class<?> type : SYNC_CODE) {
                // nest member 까지 — record·내부 클래스는 별도 class 파일이다.
                for (Class<?> member : type.getNestMembers()) {
                    byte[] bytes = classBytes(member);
                    if (bytes == null) return null;
                    digest.update(member.getName().getBytes(StandardCharsets.UTF_8));
                    digest.update(bytes);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] classBytes(Class<?> type) {
        String resource = type.getName().substring(type.getName().lastIndexOf('.') + 1) + ".class";
        try (InputStream in = type.getResourceAsStream(resource)) {
            if (in != null) return in.readAllBytes();
        } catch (Exception e) {
            // 아래로 — 읽지 못한 것과 같다.
        }
        log.warn("SeedLoader: class 파일을 읽지 못해 이번 기동은 모든 Universe 를 맞춘다 — {}", type.getName());
        return null;
    }

    /**
     * 이미 만들어진 Universe 의 표준 context 를 맞춘다 — main 은 <b>새 커밋을 만들어</b> 거기 쓰고, 살아 있는
     * Branch 는 직접 쓴다. 바꿀 것이 없으면 커밋도 만들지 않는다.
     *
     * <p>배선(node 배선·agentTypes)도 version 의 값이라 같은 규칙이다 — main 의 배선을 고칠 일이 있으면 그것도
     * 커밋을 만드는 이유가 된다.
     */
    public void seedUniverse(Long universeId) {
        sync(universeId, true);
    }

    /**
     * 설치 흐름의 context 복구 — {@link #seedUniverse} 와 같되 PR 이 열린 Branch 는 쓰지 않는다. PR open 은 freeze 라
     * 거기 쓰면 승인자가 검토한 것과 다른 것이 반영된다. 사람이 부르는 자리라 그 Branch 를 돌려준다.
     *
     * @return 쓰지 않고 건너뛴 Branch 이름
     */
    public List<String> repairUniverse(Long universeId) {
        return sync(universeId, false);
    }

    private List<String> sync(Long universeId, boolean includeOpenPullRequests) {
        if (syncMainOf(universeId) == null) return List.of();
        return syncBranchesOf(universeId, includeOpenPullRequests).frozen();
    }

    /** @return 맞춘 뒤의 main. active main 이 없으면 null */
    private Long syncMainOf(Long universeId) {
        LayerVersion main = versionQueryService.findMainVersion(universeId).orElse(null);
        if (main == null) {
            log.warn("SeedLoader: universeId={} 에 active main 이 없다 — 건너뛴다", universeId);
            return null;
        }
        // 기동에서는 이미 옮겼다(run) — 그 뒤 기동 이관이 실패한 Universe 와 설치 흐름의 복구가 여기서 옮긴다. 멱등이다.
        migrateLegacy(universeId);
        // Branch 의 prompt 를 읽는 데는 Branch 수만큼 든다 — main 에 옮길 옛 이름 행이 없으면(옮기기를 마친 배포는 늘
        // 그렇다) 볼 것이 없다.
        Set<PromptKey> held = hasLegacyPrompts(main.getVersionId())
                ? renamesHeldByBranches(liveBranches(universeId), new HashMap<>())
                : Set.of();

        Changes planned = new Changes();
        syncMain(main.getVersionId(), held, true, planned);
        planWiring(main.getVersionId(), planned);
        Changes onMain = new Changes();
        boolean relinked = false;
        if (!planned.isEmpty()) {
            LayerVersion target = branchService.advanceMain(universeId, planned.commitMessage(), "system");
            syncMain(target.getVersionId(), held, false, onMain);
            seedScopes(target.getVersionId());
            repointNodes(target.getVersionId(), onMain.renamed);
            relinked = relinkTools(target.getVersionId(), onMain.retiredTools, false)
                    | relinkSplitPrompts(target.getVersionId(), false);
            log.info("SeedLoader: universeId={} main {} → {} — {}", universeId, main.getVersionId(),
                    target.getVersionId(), onMain.summary());
            main = target;
        }
        onMain.keptLegacy.forEach(key -> log.warn("SeedLoader: universeId={} prompt '{}' description '{}' 은"
                        + " 표준값의 어느 판과도 달라 운영자 행으로 남긴다 — 표준값은 '{}' 로 따로 있고, 그 행을 가리키던"
                        + " node 는 계속 운영자 행을 쓴다.",
                universeId, key.name(), key.legacyDescription(), key.seedDescription()));
        // Branch 를 기다리지 않고 알린다 — 질의가 새 main 을 읽게 하는 것이 이 단계를 앞에 둔 이유다.
        if (!planned.isEmpty() || relinked) {
            eventPublisher.publishEvent(new SemanticCacheEvents.AgentConfigChanged(
                    "context seed sync main (universeId=" + universeId + ")"));
        }
        return main.getVersionId();
    }

    private boolean hasLegacyPrompts(Long versionId) {
        Set<String> legacy = new HashSet<>();
        for (PromptEntry entry : SeedManifest.promptEntries()) {
            String description = new PromptKey(entry.name, entry.description).legacyDescription();
            if (description != null) legacy.add(entry.name + "\n" + description);
        }
        return promptMainRepository.findByVersionId(versionId).stream()
                .anyMatch(p -> p.isActive() && legacy.contains(p.getPromptName() + "\n" + p.getDescription()));
    }

    /**
     * @param branches 맞추려고 읽은 살아 있는 Branch — PR 이 열려 건너뛴 것도 든다
     * @param frozen   PR 이 열려 쓰지 않은 Branch 이름
     */
    private record BranchSync(List<LayerVersion> branches, List<String> frozen) {}

    /** 지금의 main 을 기준으로 살아 있는 Branch 를 맞춘다 — main 단계 뒤에 생긴 Branch 도 맞춘다. */
    private BranchSync syncBranchesOf(Long universeId, boolean includeOpenPullRequests) {
        LayerVersion main = versionQueryService.findMainVersion(universeId).orElse(null);
        List<LayerVersion> branches = liveBranches(universeId);
        if (main == null || branches.isEmpty()) return new BranchSync(branches, List.of());
        // 한 번의 맞추기 안에서 Branch·fork 지점의 prompt 는 한 번만 읽는다 — fork 지점은 여러 Branch 가 같이 쓰는
        // 옛 main 이고, Branch 는 옮기기 판정과 맞추기가 각각 읽는다.
        Map<Long, Prompts> readOnce = new HashMap<>();
        Changes onBranches = new Changes();
        List<String> frozen = new ArrayList<>();
        boolean relinked = false;
        // Branch 맞추기는 main 을 쓰지 않는다 — 한 번 읽어 모든 Branch 가 같이 본다.
        Prompts mainRows = promptsOnce(readOnce, main.getVersionId());
        for (LayerVersion branch : branches) {
            if (!includeOpenPullRequests && branch.getStatus() == LayerVersionStatus.PR_OPEN) {
                frozen.add(branch.getBranchName());
                continue;
            }
            Changes mine = new Changes();
            syncBranch(branch, mainRows, mine, readOnce);
            seedScopes(branch.getVersionId());
            repointNodes(branch.getVersionId(), mine.renamed);
            relinked |= relinkTools(branch.getVersionId(), mine.retiredTools, false)
                    | relinkSplitPrompts(branch.getVersionId(), false);
            onBranches.addAll(mine);
        }
        if (!onBranches.isEmpty()) {
            log.info("SeedLoader: universeId={} Branch {}개 — {}", universeId, branches.size() - frozen.size(),
                    onBranches.summary());
        }
        if (!frozen.isEmpty()) {
            log.info("SeedLoader: universeId={} PR 이 열린 Branch {} 는 맞추지 않았다 — PR 을 병합하거나 취소한 뒤 다시"
                    + " 맞춘다.", universeId, frozen);
        }
        if (!onBranches.isEmpty() || relinked) {
            eventPublisher.publishEvent(new SemanticCacheEvents.AgentConfigChanged(
                    "context seed sync (universeId=" + universeId + ")"));
        }
        return new BranchSync(branches, frozen);
    }

    /**
     * 이 Universe 의 active main 에 표준 prompt·tool·response format 이 아예 없는 자리가 몇 건인가 —
     * 옛 이름의 같은 prompt 가 켜져 있으면 빠진 것이 아니다(node 가 그것을 가리킨다). {@code 0} 이면 질의가 지시를
     * 못 찾아 죽을 일은 없다. main 이 없으면 {@code -1} — "0 건 부족" 과 "잴 수 없음" 은 다른 상태다.
     */
    public int countMissingForUniverse(Long universeId) {
        return versionQueryService.findMainVersion(universeId)
                .map(main -> countMissing(main.getVersionId()))
                .orElse(-1);
    }

    // 꺼진 행은 없는 행으로 센다 — 맞추기가 그렇게 보고 넣고, 실행도 켜진 행만 읽는다.
    private int countMissing(Long versionId) {
        Set<String> prompts = new HashSet<>();
        promptMainRepository.findByVersionId(versionId).stream().filter(PromptMain::isActive)
                .forEach(p -> prompts.add(p.getPromptName() + "\n" + p.getDescription()));
        int missing = 0;
        for (PromptEntry entry : SeedManifest.promptEntries()) {
            String legacy = SeedOwnership.legacyDescriptionOf(entry.description);
            if (!prompts.contains(entry.name + "\n" + entry.description)
                    && (legacy == null || !prompts.contains(entry.name + "\n" + legacy))) {
                missing++;
            }
        }
        Set<String> tools = caseInsensitive();
        toolMainRepository.findByVersionId(versionId).stream().filter(ToolMain::isActive)
                .forEach(t -> tools.add(t.getToolName()));
        for (ToolEntry entry : SeedManifest.toolEntries()) {
            if (!tools.contains(entry.name)) missing++;
        }
        Set<String> formats = caseInsensitive();
        responseFormatMainRepository.findByVersionId(versionId).stream().filter(ResponseFormatMain::isActive)
                .forEach(f -> formats.add(f.getFormatName()));
        for (ResponseFormatEntry entry : SeedManifest.responseFormatEntries()) {
            if (!formats.contains(entry.name)) missing++;
        }
        return missing;
    }

    /**
     * 아직 아무도 보지 않은 version 에 표준값을 채운다. Universe 생성이 최초 main 커밋을 만든 직후에 부른다 — 그 커밋은 빈
     * 스냅샷이라 직접 채우는 것이 맞고, 그래야 새 Universe 가 prompt 0 건으로 태어나지 않는다.
     */
    public void seedInto(Long versionId) {
        // 태그를 행보다 먼저 심는다 — 행이 먼저 들어가면 이행이 그 이름 전부를 "옛 구조에서 태그 없음" 으로
        // 적고, seed 는 이름이 있다고 건너뛰어 새 Universe 가 전부 universal 로 태어난다.
        versionQueryService.findVersionById(versionId).ifPresent(v -> migrateWiring(v.getUniverseId()));
        seedScopes(versionId);
        syncMain(versionId, Set.of(), false, new Changes());
    }

    /**
     * 옛 저장 자리의 배선을 version 으로 옮긴다 — 더 옛 구조 → Universe 단위 → version 순서라 순서대로 부른다.
     * 빈 실릴 node 채우기는 옮긴 값 위에서 하므로 맨 뒤다. 각 이행은 멱등이다.
     */
    private void migrateLegacy(Long universeId) {
        migrateWiring(universeId);
        versionSettingService.migrateLegacy(universeId);
    }

    private void migrateWiring(Long universeId) {
        contextScopeMigration.migrate(universeId);
        customContextScopeMigration.migrate(universeId);
        wiringVersioning.migrateLegacyScopes(universeId);
        wiringVersioning.migrateLegacyNodes(universeId);
        customContextNodesBackfill.fillUniverse(universeId);
    }

    /** main 의 배선을 고칠 일이 있는지만 본다 — 있으면 {@code planned} 에 적어 커밋을 만들게 한다. */
    private void planWiring(Long mainVersionId, Changes planned) {
        boolean scopes = contextScopeService.missingAny(ContextScopeKind.PROMPT, mainVersionId,
                        SeedManifest.promptEntries().stream().map(e -> e.name).toList())
                || contextScopeService.missingAny(ContextScopeKind.RESPONSE_FORMAT, mainVersionId,
                        SeedManifest.responseFormatEntries().stream().map(e -> e.name).toList());
        if (scopes) planned.wiring.add("agentTypes");
        if (relinkTools(mainVersionId, planned.retiredTools, true)) planned.wiring.add("node tools");
        if (relinkSplitPrompts(mainVersionId, true)) planned.wiring.add("node prompts");
    }

    /**
     * 매니페스트의 agentTypes 를 그 version 에 insert-if-absent 로 심는다. 행의 유무와 무관하다 —
     * 이름이 적혀 있으면(빈 set 이어도) 운영자의 값이라 손대지 않는다.
     */
    public void seedScopes(Long versionId) {
        int written = 0;
        for (PromptEntry entry : SeedManifest.promptEntries()) {
            if (contextScopeService.seedIfAbsent(ContextScopeKind.PROMPT, versionId,
                    entry.name, parseAgentTypes(entry.agentTypes))) written++;
        }
        for (ResponseFormatEntry entry : SeedManifest.responseFormatEntries()) {
            if (contextScopeService.seedIfAbsent(ContextScopeKind.RESPONSE_FORMAT, versionId,
                    entry.name, parseAgentTypes(entry.agentTypes))) written++;
        }
        if (written > 0) {
            log.info("SeedLoader: agentTypes seeded={} versionId={}", written, versionId);
        }
    }

    // ===== main =====

    /** @param dryRun true 면 무엇이 바뀔지 {@code changes} 에 적기만 한다. */
    void syncMain(Long versionId, Set<PromptKey> held, boolean dryRun, Changes changes) {
        syncMainPrompts(versionId, held, dryRun, changes);
        syncTools(versionId, dryRun, changes);
        syncResponseFormats(versionId, dryRun, changes);
    }

    private void syncMainPrompts(Long versionId, Set<PromptKey> held, boolean dryRun, Changes changes) {
        Prompts rows = prompts(versionId);
        for (PromptEntry entry : SeedManifest.promptEntries()) {
            String body = promptBody(entry);
            if (body == null || body.isEmpty()) {
                log.warn("SeedLoader: prompt content empty for name={} description={} file={}",
                        entry.name, entry.description, entry.file);
                continue;
            }
            PromptKey key = new PromptKey(entry.name, entry.description);
            PromptMain seeded = rows.row(entry.name, entry.description);
            PromptMain legacy = key.legacyDescription() == null ? null
                    : rows.active(entry.name, key.legacyDescription());
            boolean movable = legacy != null && !held.contains(key)
                    && history.isStock(entry.name, key.legacyDescription(), rows.content(legacy));
            if (seeded != null) {
                if (!seeded.isActive()) {
                    changes.inserted.add("prompt " + key);
                    if (!dryRun) insertInPlace(seeded);
                }
                if (!sameBody(body, rows.content(seeded))) {
                    changes.updated.add("prompt " + key);
                    if (!dryRun) promptContentHelper.write(seeded.getId(), body);
                }
                // 미뤄 둔 옮기기 — 미루는 동안 seed 이름 행이 따로 섰으니 옛 행을 내리고 node 를 옮기는 것이 옮기기다.
                // 이것이 없으면 seed 이름 행이 있다는 이유로 Branch 가 사라진 뒤에도 영영 옮기지 않는다.
                if (movable) {
                    changes.renamed.add(key);
                    if (!dryRun) retireLegacy(legacy);
                }
                continue;
            }
            if (movable) {
                changes.renamed.add(key);
                if (!dryRun) rename(legacy, key, body);
                continue;
            }
            if (legacy != null) changes.keptLegacy.add(key);
            changes.inserted.add("prompt " + key);
            if (!dryRun) insertPrompt(versionId, entry, body);
        }
        retireStaleSeedPrompts(rows, "", dryRun, changes);
    }

    /** manifest 에서 빠진 {@code seed} 이름의 prompt — 제품이 더는 싣지 않는 표준값이다. */
    private void retireStaleSeedPrompts(Prompts rows, String where, boolean dryRun, Changes changes) {
        Set<String> manifest = new HashSet<>();
        SeedManifest.promptEntries().forEach(e -> manifest.add(e.name + "\n" + e.description));
        for (PromptMain row : rows.rows()) {
            if (!row.isActive() || !SeedOwnership.isReserved(row.getDescription())
                    || manifest.contains(row.getPromptName() + "\n" + row.getDescription())) {
                continue;
            }
            changes.retired.add(where + "prompt " + row.getPromptName() + "/" + row.getDescription());
            if (!dryRun) {
                row.deactivate();
                promptMainRepository.save(row);
            }
        }
    }

    // ===== Branch =====

    private List<LayerVersion> liveBranches(Long universeId) {
        List<LayerVersion> out = new ArrayList<>();
        for (LayerVersionStatus status : List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN)) {
            out.addAll(versionRepository.findByUniverseIdAndBranchNameNotAndStatusOrderByCreatedAtDesc(
                    universeId, LayerVersion.MAIN_BRANCH_NAME, status));
        }
        return out;
    }

    /** 살아 있는 Branch 가 fork 뒤에 고친 옛 이름의 표준 prompt — 그 이름은 이번 기동에 옮기지 않는다. */
    private Set<PromptKey> renamesHeldByBranches(List<LayerVersion> branches, Map<Long, Prompts> readOnce) {
        Set<PromptKey> held = new HashSet<>();
        for (LayerVersion branch : branches) {
            Prompts mine = promptsOnce(readOnce, branch.getVersionId());
            Prompts base = baseOf(branch).map(id -> promptsOnce(readOnce, id)).orElse(null);
            for (PromptEntry entry : SeedManifest.promptEntries()) {
                PromptKey key = new PromptKey(entry.name, entry.description);
                if (key.legacyDescription() == null) continue;
                PromptMain edited = mine.active(entry.name, key.legacyDescription());
                if (edited == null) continue;
                PromptMain original = base == null ? null : base.active(entry.name, key.legacyDescription());
                if (original == null || !sameBody(mine.content(edited), base.content(original))) {
                    if (held.add(key)) {
                        log.warn("SeedLoader: Branch '{}' 가 prompt '{}' description '{}' 을 고쳐 두어 '{}' 로 옮기지"
                                        + " 않는다 — 그 Branch 를 merge 하거나 지운 뒤 재기동하면 옮긴다.",
                                branch.getBranchName(), entry.name, key.legacyDescription(), key.seedDescription());
                    }
                }
            }
        }
        return held;
    }

    private void syncBranch(LayerVersion branch, Prompts mainRows, Changes changes, Map<Long, Prompts> readOnce) {
        Long versionId = branch.getVersionId();
        Long baseId = baseOf(branch).orElse(null);
        Prompts rows = promptsOnce(readOnce, versionId);
        Prompts base = baseId == null ? null : promptsOnce(readOnce, baseId);
        for (PromptEntry entry : SeedManifest.promptEntries()) {
            String body = promptBody(entry);
            if (body == null || body.isEmpty()) continue;
            PromptKey key = new PromptKey(entry.name, entry.description);
            PromptMain seeded = rows.row(entry.name, entry.description);
            // main 이 옮긴 이름만 따라 옮긴다 — 이 Branch 의 node 배선도 함께 옮긴다(seedUniverse 의 repointNodes).
            PromptMain legacy = key.legacyDescription() == null ? null
                    : rows.active(entry.name, key.legacyDescription());
            PromptMain original = legacy == null || base == null ? null
                    : base.active(entry.name, key.legacyDescription());
            boolean movedOnMain = legacy != null && mainRows.active(entry.name, entry.description) != null
                    && mainRows.active(entry.name, key.legacyDescription()) == null;
            boolean movable = legacy != null && original != null && movedOnMain
                    && sameBody(rows.content(legacy), base.content(original));
            if (seeded != null) {
                if (!seeded.isActive()) {
                    changes.inserted.add(branch.getBranchName() + " prompt " + key);
                    insertInPlace(seeded);
                }
                if (!sameBody(body, rows.content(seeded))) {
                    changes.updated.add(branch.getBranchName() + " prompt " + key);
                    promptContentHelper.write(seeded.getId(), body);
                }
                if (movable) {
                    changes.renamed.add(key);
                    retireLegacy(legacy);
                }
                continue;
            }
            if (movable) {
                changes.renamed.add(key);
                rename(legacy, key, body);
                continue;
            }
            changes.inserted.add(branch.getBranchName() + " prompt " + key);
            insertPrompt(versionId, entry, body);
        }
        retireStaleSeedPrompts(rows, branch.getBranchName() + " ", false, changes);
        syncTools(versionId, false, changes);
        syncResponseFormats(versionId, false, changes);
    }

    private Optional<Long> baseOf(LayerVersion branch) {
        Long sourceId = branch.getSourceVersionId();
        return sourceId != null && versionRepository.existsById(sourceId) ? Optional.of(sourceId) : Optional.empty();
    }

    // ===== tool · response format =====

    private void syncTools(Long versionId, boolean dryRun, Changes changes) {
        List<ToolMain> loaded = toolMainRepository.findByVersionId(versionId);
        Map<String, ToolMain> rows = byName(loaded, ToolMain::getToolName);
        Set<Long> renamedIds = new HashSet<>();
        for (ToolEntry entry : SeedManifest.toolEntries()) {
            // 대소문자 무시 — 케이스만 바꾼 개명(editTable → EditTable)이 중복 행을 만들면 안 된다. 행 이름은
            // 그대로 둔다: node 의 toolNameList 가 그 철자로 가리키고, 핸들러 match 는 대소문자를 안 가린다.
            ToolMain row = rows.get(entry.name);
            ToolMain former = row != null ? null : activeFormer(rows, entry);
            if (former != null) {
                renamedIds.add(former.getId());
                changes.renamedTools.add(former.getToolName() + " → " + entry.name);
                if (!dryRun) {
                    former.setToolName(entry.name);
                    former.setDescription(entry.description);
                    former.setParameters(entry.parameters);
                    toolMainRepository.save(former);
                }
                continue;
            }
            if (row == null) {
                changes.inserted.add("tool " + entry.name);
                if (!dryRun) {
                    toolMainRepository.save(ToolMain.builder()
                            .versionId(versionId)
                            .toolName(entry.name)
                            .description(entry.description)
                            .parameters(entry.parameters)
                            .status(PromptStatus.ACTIVE)
                            .build());
                }
                continue;
            }
            // 꺼진 표준 도구 행은 치운 옛 행이라 없는 행으로 보고 넣는다 — 같은 이름 행이 하나뿐이라 그 행을 재사용한다.
            // 운영자 표면은 제품 소유 행을 끄지 못하니 지켜 줄 상태가 아니다. 그대로 두면 manifest 에 있는데도 조립에서 빠진다.
            if (!row.isActive()) {
                changes.inserted.add("tool " + row.getToolName());
                if (!dryRun) {
                    row.reactivate();
                    row.setDescription(entry.description);
                    row.setParameters(entry.parameters);
                    toolMainRepository.save(row);
                }
                continue;
            }
            if (sameText(row.getDescription(), entry.description) && sameJson(row.getParameters(), entry.parameters)) {
                continue;
            }
            changes.updated.add("tool " + row.getToolName());
            if (!dryRun) {
                row.setDescription(entry.description);
                row.setParameters(entry.parameters);
                toolMainRepository.save(row);
            }
        }
        // 부르면 아무 일도 안 일어나는 행 — 남겨 두면 node 에 붙은 채 매 조립마다 조용히 빠진다.
        // 위에서 넣은 행은 표준값의 이름이라 대상이 아니다 — 읽어 둔 행만 본다.
        for (ToolMain row : loaded) {
            if (row.isActive() && !renamedIds.contains(row.getId()) && toolCoverage.isUnhandled(row.getToolName())) {
                changes.retiredTools.add(row.getToolName());
                changes.retired.add("tool " + row.getToolName());
                if (!dryRun) {
                    row.deactivate();
                    toolMainRepository.save(row);
                }
            }
        }
    }

    private static ToolMain activeFormer(Map<String, ToolMain> rows, ToolEntry entry) {
        if (entry.formerNames == null) return null;
        for (String name : entry.formerNames) {
            ToolMain row = rows.get(name);
            if (row != null && row.isActive()) return row;
        }
        return null;
    }

    /**
     * 그 version 의 node 배선에서 옛 이름은 새 이름으로 바꾸고, 이번에 내린 도구는 뗀다. MCP 도구 이름은 둘 어디에도
     * 들 수 없다. 옛 이름에서 갈라져 나온 도구({@code splitFrom})는 그 옛 이름이 있던 node 에 함께 붙인다.
     *
     * <p>함정: 갈라진 도구는 옛 이름이 배선에 남아 있을 때만 붙인다 — 옮긴 뒤에도 붙이면 운영자가 뗀 도구가 기동마다 돌아온다.
     *
     * @param dryRun true 면 고칠 것이 있는지만 본다
     * @return 고친(dryRun 이면 고칠) node 가 있는가
     */
    private boolean relinkTools(Long versionId, List<String> retired, boolean dryRun) {
        Map<String, String> renamed = SeedManifest.readSeededFormerNames();
        Map<String, List<String>> split = SeedManifest.readSeededSplitTools();
        Set<String> dropped = caseInsensitive();
        dropped.addAll(retired);
        boolean changed = false;
        for (NodeConfig nc : nodeConfigRepository.findByVersionId(versionId)) {
            List<String> linked = nc.getToolNameList();
            Set<String> seen = caseInsensitive();
            List<String> next = new ArrayList<>();
            for (String name : linked) {
                String current = renamed.getOrDefault(name, name);
                if (current.equals(name) && dropped.contains(name)) continue;
                if (seen.add(current)) next.add(current);
                for (String part : split.getOrDefault(name, List.of())) {
                    if (seen.add(part)) next.add(part);
                }
            }
            if (!next.equals(linked)) {
                changed = true;
                if (dryRun) continue;
                nc.setToolNameList(next);
                nodeConfigRepository.save(nc);
            }
        }
        return changed;
    }

    /**
     * 하나였던 표준 prompt 를 가리키던 node 를 나뉜 둘로 옮긴다 — 옛 행은 같은 맞추기가 내리므로, 두지 않으면 그 node 는 prompt
     * 없이 돌다 조용히 탈락한다. 새로 태어나는 node 는 관례(DefaultPromptWiring)가 둘을 고른다.
     *
     * @param dryRun true 면 고칠 것이 있는지만 본다
     * @return 고친(dryRun 이면 고칠) node 가 있는가
     */
    private boolean relinkSplitPrompts(Long versionId, boolean dryRun) {
        Map<String, String> split = SeedManifest.readSplitPrompts();
        if (split.isEmpty()) return false;
        boolean changed = false;
        for (NodeConfig nc : nodeConfigRepository.findByVersionId(versionId)) {
            String former = split.get(nc.getContextName());
            if (former == null || !former.equals(nc.getUserPromptDescription())) continue;
            changed = true;
            if (dryRun) continue;
            // 운영자가 따로 고른 system 은 둔다 — 나누기 전 표준은 system 이 비어 있었다
            if (nc.getSystemPromptDescription() == null) nc.setSystemPromptDescription(SeedOwnership.SYSTEM);
            nc.setUserPromptDescription(SeedOwnership.USER);
            nodeConfigRepository.save(nc);
        }
        return changed;
    }

    private void syncResponseFormats(Long versionId, boolean dryRun, Changes changes) {
        Map<String, ResponseFormatMain> rows = byName(
                responseFormatMainRepository.findByVersionId(versionId), ResponseFormatMain::getFormatName);
        for (ResponseFormatEntry entry : SeedManifest.responseFormatEntries()) {
            ResponseFormatMain row = rows.get(entry.name);
            if (row == null) {
                changes.inserted.add("responseFormat " + entry.name);
                if (!dryRun) {
                    responseFormatMainRepository.save(ResponseFormatMain.builder()
                            .versionId(versionId)
                            .formatName(entry.name)
                            .description(entry.description)
                            .schema(entry.schema)
                            .status(PromptStatus.ACTIVE)
                            .build());
                }
                continue;
            }
            // 도구와 같다 — 편집 막기 이전 삭제로 꺼진 표준 response format 도 없는 행으로 보고 그 행을 재사용해 넣는다.
            if (!row.isActive()) {
                changes.inserted.add("responseFormat " + row.getFormatName());
                if (!dryRun) {
                    row.reactivate();
                    row.setDescription(entry.description);
                    row.setSchema(entry.schema);
                    responseFormatMainRepository.save(row);
                }
                continue;
            }
            if (sameText(row.getDescription(), entry.description) && sameJson(row.getSchema(), entry.schema)) {
                continue;
            }
            changes.updated.add("responseFormat " + row.getFormatName());
            if (!dryRun) {
                row.setDescription(entry.description);
                row.setSchema(entry.schema);
                responseFormatMainRepository.save(row);
            }
        }
    }

    // ===== prompt 행 =====

    private void insertPrompt(Long versionId, PromptEntry entry, String body) {
        PromptMain saved = promptMainRepository.save(PromptMain.builder()
                .versionId(versionId)
                .promptName(entry.name)
                .description(entry.description)
                .status(PromptStatus.ACTIVE)
                .build());
        promptContentHelper.write(saved.getId(), body);
    }

    private void rename(PromptMain legacy, PromptKey key, String body) {
        legacy.setDescription(key.seedDescription());
        promptMainRepository.save(legacy);
        promptContentHelper.write(legacy.getId(), body);
    }

    private void retireLegacy(PromptMain legacy) {
        legacy.deactivate();
        promptMainRepository.save(legacy);
    }

    // 꺼진 seed 이름 행은 지난 기동이 내렸거나 편집 막기 이전에 지운 옛 표준 행이다 — 지켜 줄 상태가 아니라 없는 행이다.
    // 같은 이름의 행은 하나뿐이라(유일성 제약) 새로 만들지 않고 그 행을 재사용해 넣는다.
    private void insertInPlace(PromptMain disabled) {
        disabled.reactivate();
        promptMainRepository.save(disabled);
    }

    /** 그 version 에서 옛 이름을 가리키던 node 를 옮긴 이름으로. */
    private void repointNodes(Long versionId, List<PromptKey> renamed) {
        if (renamed.isEmpty()) return;
        for (NodeConfig nc : nodeConfigRepository.findByVersionId(versionId)) {
            boolean changed = false;
            for (PromptKey key : renamed) {
                if (!key.name().equals(nc.getContextName())) continue;
                if (key.legacyDescription().equals(nc.getSystemPromptDescription())) {
                    nc.setSystemPromptDescription(key.seedDescription());
                    changed = true;
                }
                if (key.legacyDescription().equals(nc.getUserPromptDescription())) {
                    nc.setUserPromptDescription(key.seedDescription());
                    changed = true;
                }
            }
            if (changed) nodeConfigRepository.save(nc);
        }
    }

    private Prompts promptsOnce(Map<Long, Prompts> readOnce, Long versionId) {
        return readOnce.computeIfAbsent(versionId, this::prompts);
    }

    private Prompts prompts(Long versionId) {
        List<PromptMain> rows = promptMainRepository.findByVersionId(versionId);
        return new Prompts(rows, promptContentHelper.readBatch(rows.stream().map(PromptMain::getId).toList()));
    }

    /** 한 version 의 prompt 행과 본문. */
    private record Prompts(List<PromptMain> rows, Map<Long, String> contents) {

        PromptMain row(String name, String description) {
            return rows.stream()
                    .filter(p -> name.equals(p.getPromptName()) && description.equals(p.getDescription()))
                    .findFirst().orElse(null);
        }

        PromptMain active(String name, String description) {
            PromptMain row = row(name, description);
            return row != null && row.isActive() ? row : null;
        }

        String content(PromptMain row) {
            return contents.get(row.getId());
        }
    }

    record PromptKey(String name, String seedDescription) {
        String legacyDescription() {
            return SeedOwnership.legacyDescriptionOf(seedDescription);
        }

        @Override
        public String toString() {
            return name + "/" + seedDescription;
        }
    }

    /** 한 번의 맞추기가 바꾼(또는 바꿀) 것. */
    static final class Changes {
        final List<String> inserted = new ArrayList<>();
        final List<String> updated = new ArrayList<>();
        final List<PromptKey> renamed = new ArrayList<>();
        final List<PromptKey> keptLegacy = new ArrayList<>();
        final List<String> retired = new ArrayList<>();
        final List<String> retiredTools = new ArrayList<>();
        final List<String> renamedTools = new ArrayList<>();
        final List<String> wiring = new ArrayList<>();

        boolean isEmpty() {
            return inserted.isEmpty() && updated.isEmpty() && renamed.isEmpty() && retired.isEmpty()
                    && renamedTools.isEmpty() && wiring.isEmpty();
        }

        void addAll(Changes other) {
            inserted.addAll(other.inserted);
            updated.addAll(other.updated);
            renamed.addAll(other.renamed);
            keptLegacy.addAll(other.keptLegacy);
            retired.addAll(other.retired);
            retiredTools.addAll(other.retiredTools);
            renamedTools.addAll(other.renamedTools);
            wiring.addAll(other.wiring);
        }

        String summary() {
            return "추가 " + inserted.size() + " · 갱신 " + updated.size() + " · 이름 옮김 "
                    + (renamed.size() + renamedTools.size()) + " · 내림 " + retired.size()
                    + (wiring.isEmpty() ? "" : " · 배선 " + String.join(", ", wiring));
        }

        // 덮어쓴 이름을 커밋에 남긴다 — 운영자가 고쳐 둔 값이었다면 Branch 이력에서 직전 커밋을 찾아 custom
        // context 로 옮길 단서가 이것이다. 폭을 넘으면 뒤의 이름을 빼고 뺀 수를 적는다 — 그냥 자르면 남은 목록이
        // 전부로 읽힌다. 뺀 이름은 직전 version 과 비교하면 나온다.
        String commitMessage() {
            int named = updated.size() + renamedTools.size() + retired.size();
            for (int kept = named; kept > 0; kept--) {
                String message = commitMessage(kept, named - kept);
                if (message.getBytes(StandardCharsets.UTF_8).length <= COMMIT_MESSAGE_MAX_BYTES) return message;
            }
            return Utf8Text.truncateToBytes(commitMessage(0, named), COMMIT_MESSAGE_MAX_BYTES);
        }

        private String commitMessage(int kept, int omitted) {
            StringBuilder message = new StringBuilder("seed: 표준 context 맞춤 — ").append(summary());
            int left = appendNames(message, "갱신", updated, kept);
            left = appendNames(message, "개명", renamedTools, left);
            appendNames(message, "내림", retired, left);
            if (omitted > 0) message.append(" (이름 ").append(omitted).append("개 생략 — 직전 version 과 비교)");
            return message.toString();
        }

        private static int appendNames(StringBuilder message, String label, List<String> names, int left) {
            int count = Math.min(left, names.size());
            if (count > 0) {
                message.append(" (").append(label).append(": ")
                        .append(String.join(", ", names.subList(0, count))).append(')');
            }
            return left - count;
        }
    }

    // ===== 비교 =====

    private static boolean sameBody(String a, String b) {
        if (a == null || b == null) return a == b;
        return SeedPromptHistory.fingerprint(a).equals(SeedPromptHistory.fingerprint(b));
    }

    private static boolean sameText(String a, String b) {
        return Objects.equals(a == null ? null : a.strip(), b == null ? null : b.strip());
    }

    /** 공백·키 배치만 다른 JSON 은 같은 값이다 — 아니면 manifest 를 다시 쓴 릴리스마다 헛 커밋이 생긴다. */
    private static boolean sameJson(String a, String b) {
        if (a == null || b == null) return sameText(a, b);
        try {
            JsonNode left = JsonMappers.DEFAULT.readTree(a);
            JsonNode right = JsonMappers.DEFAULT.readTree(b);
            return Objects.equals(left, right);
        } catch (Exception e) {
            return sameText(a, b);
        }
    }

    private static <T> Map<String, T> byName(List<T> rows, Function<T, String> name) {
        Map<String, T> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (T row : rows) {
            out.putIfAbsent(name.apply(row), row);
        }
        return out;
    }

    private static Set<String> caseInsensitive() {
        return new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    }

    // ===== manifest =====

    /** 이 배포가 고른 언어 판의 표준 prompt 본문({@link SeedPromptLanguage}). */
    private String promptBody(PromptEntry entry) {
        return SeedManifest.readClasspath("seed/" + promptLanguage.file(entry.file));
    }

    /**
     * yaml 의 agentTypes: [BOT, NL2SQL] → Set&lt;AgentType&gt;.
     * null/empty → empty set (universal). 잘못된 enum 이름은 fail-fast.
     */
    private static Set<AgentType> parseAgentTypes(List<String> values) {
        if (values == null || values.isEmpty()) return new HashSet<>();
        Set<AgentType> out = new HashSet<>();
        for (String v : values) {
            if (v == null || v.isBlank()) continue;
            out.add(AgentType.valueOf(v));
        }
        return out;
    }

}
