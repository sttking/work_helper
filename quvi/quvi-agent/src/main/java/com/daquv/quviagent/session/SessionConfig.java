package com.daquv.quviagent.session;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.springframework.core.Ordered;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.coordination.RequestOwner;
import com.daquv.quviagent.coordination.Sweeper;
import com.daquv.quviagent.credential.ClaudeUsage;
import com.daquv.quviagent.credential.FullAccountNotices;
import com.daquv.quviagent.credential.OrchestratorAccounts;
import com.daquv.quviagent.credential.OrchestratorCredentials;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.codex.CodexAdapter;
import com.daquv.quviagent.adapter.claude.ClaudeAdapter;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.nativeloop.NativeLoopAdapter;
import com.daquv.quviagent.adapter.nativeloop.NativeLoopSettings;
import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountDeletions;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.apps.AppConfirmationUses;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.DeploymentReads;
import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quviagent.license.DeploymentLicense;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.llmsetting.RegisteredModel;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PersonalServers;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.nativeapp.SessionPcNets;
import com.daquv.quviagent.runtime.llm.TurnModels;
import com.daquv.quviagent.sandbox.SandboxProfiles;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.SandboxSettings;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.FollowUpQuestions;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.runtime.tool.webpage.WebPages;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackends;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.settings.Branding;
import com.daquv.quviagent.settings.DeploymentLanguage;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.settings.WebSearchSettings;
import com.daquv.quviagent.settings.ImageAttachmentPolicy;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.group.PersonDirectory;
import com.daquv.quviagent.workspace.RoomFiles;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.MessageReactionStore;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.settings.RoomSettings;
import com.daquv.quviagent.permission.Permissions;
import com.daquv.quviagent.group.GroupFeature;
import com.daquv.quviagent.group.Groups;
import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionWaitStore;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.ops.DesktopLogTools;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.pccall.AppNotices;
import com.daquv.quviagent.push.PhoneStore;
import com.daquv.quviagent.push.Phones;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.toolscreen.ToolScreenStore;
import com.daquv.quviagent.toolscreen.TurnToolScreens;
import com.daquv.quviagent.trigger.TriggerTools;
import com.daquv.quviagent.words.PersonLanguage;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;

/**
 * 대화 면의 부품 — 설정된 어댑터 하나({@code nativeloop})와 그것을 쓰는 서비스. 늘 선다: 신원 검증기({@code IdentityVerifier})·
 * 일의 계정 확인({@code PersonRuns})은 quring 의 발급자다 — 발급자 주소가 비면 기동하지 않는다. MCP 서버의 grant
 * ({@code PersonMcpTokens})는 서버마다 사람이 동의한 것이다. 붙은 MCP 서버는 없어도 선다 — 턴에 MCP 도구가 없을 뿐이다.
 */
@Configuration
class SessionConfig {

    // 결과 파일을 옮기고 턴을 여는 데 드는 때 — 쥔 인스턴스가 죽으면 이만큼 뒤에 다른 쪽이 잇는다.
    private static final long REPORT_LEASE_SECONDS = 120;
    private static final String SHARED = "'${quvi.agent.instance-address:}' != '' and ${quvi.agent.coordination.enabled:true}";

    /**
     * 배포의 기본 모델 — 배포가 등록한 모델 가운데 기본으로 정한 것. 등록·자격이 바뀌면 재시작 없이 다음 호출부터 쓴다. 턴은 대화가
     * 고른 모델로 돌고({@link TurnModels}), 이 client 는 사람을 가리지 않는 호출(웹 검색)과 기본을 고른 턴이 쓴다.
     */
    @Bean
    @ConditionalOnMissingBean(name = "deploymentLlm")
    Supplier<LlmClient> deploymentLlm(LlmModels models) {
        return models.deploymentDefault();
    }

    /** 웹 검색 — 고른 것은 턴마다 {@link WebSearchSettings} 에서 읽는다(운영자가 화면에서 고친다). */
    @Bean
    WebSearch webSearch(WebSearchSettings choice, Supplier<LlmClient> llm, LlmModels models) {
        return WebSearchBackends.deployment(choice, () -> {
            LlmConfig config = models.deploymentDefaultConfig();
            return config == null ? null : config.getModelType();
        }, models::searchConfig, llm);
    }

    /** 주소로 웹 페이지 읽기 — 상한은 이 서버를 지키는 값이다. */
    @Bean
    WebPages webPages(@Value("${quvi.agent.web-fetch.timeout-ms:30000}") long timeoutMs,
                      @Value("${quvi.agent.web-fetch.max-bytes:10485760}") int maxBytes) {
        return new WebPages(timeoutMs, maxBytes);
    }

    @Bean
    @ConditionalOnMissingBean(OrchestratorAdapter.class)
    OrchestratorAdapter orchestratorAdapter(Supplier<LlmClient> llm, LlmModels models, Relay relay, SessionStore store,
                                            WebSearch webSearch, WebPages webPages,
                                            ImageAttachmentPolicy imageAttachment, Accounts accounts,
                                            TurnCustomContext.Source customContext,
                                            OrchestratorContextEdits contextEdits, Memberships memberships,
                                            AuditLogAccess auditLog, ObjectProvider<TriggerTools> triggerTools,
                                            ObjectProvider<OperationTools> operationTools,
                                            ObjectProvider<DesktopLogTools> desktopLogs,
                                            ObjectProvider<AppSaves> appSaves,
                                            ObjectProvider<ReportMoves> reportMoves,
                                            ObjectProvider<AppTransfers> appTransfers,
                                            ObjectProvider<AreaTools> areaTools, TurnToolScreens toolScreens,
                                            LoopTuning.Source loopTuning,
                                            @Value("${quvi.agent.nativeloop.save-result-max-rows:50000}") int saveResultMaxRows,
                                            @Value("${quvi.agent.nativeloop.canvas-look-wait-ms:20000}") long canvasLookWaitMs,
                                            @Value("${quvi.agent.nativeloop.canvas-control-wait-ms:10000}") long canvasControlWaitMs,
                                            @Value("${quvi.agent.nativeloop.canvas-control-max-steps:5}") int canvasControlMaxSteps,
                                            @Value("${quvi.agent.nativeloop.follow-ups:true}") boolean followUps,
                                            @Value("${quvi.agent.nativeloop.max-subagents:3}") int maxSubagents,
                                            @Value("${quvi.agent.nativeloop.max-depth:1}") int maxDepth) {
        return new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT.withTurnOptions(saveResultMaxRows, canvasLookWaitMs,
                canvasControlWaitMs, followUps).withCanvasControlMaxSteps(canvasControlMaxSteps)
                .withSubagents(maxSubagents, maxDepth).withTuning(loopTuning), relay, store).withWebSearch(webSearch)
                .withWebPages(webPages)
                .withImageAttachments(imageAttachment)
                .withSystemAdmin(person -> accounts.usable(person)
                        .map(a -> a.roles().contains(Role.SYSTEM_ADMIN)).orElse(false))
                .withCustomContext(customContext)
                .withContextEdits(contextEdits).withAuditLog(auditLog).withTriggerTools(triggerTools.getIfAvailable())
                .withOperationTools(operationTools.getIfAvailable())
                .withDesktopLogs(desktopLogs.getIfAvailable())
                .withAreaTools(areaTools.getIfAvailable())
                .withToolScreens(toolScreens)
                .withAppSaves(appSaves.getIfAvailable())
                .withReportMoves(reportMoves.getIfAvailable()).withAppTransfers(appTransfers.getIfAvailable())
                .withTurnModels(models).withToolRules((person, universe) -> {
                    Memberships.Restrictions r = memberships.restrictions(person, universe);
                    return new ToolRules(r.toolsOff(), r.toolsAsk(), r.serversOff());
                });
    }

    /**
     * 이 배포의 오케스트레이터들 — 등록된 어댑터 빈 전부. native 는 모델이 등록돼 있을 때, 그 밖의 것은 컨테이너 샌드박스(단계 1 이상)일 때만
     * 선다(AGH-C17) — claude 는 계정 풀이 쓸 계정을 가졌을 때만. 기본은 {@code quvi.agent.orchestrator.default}.
     */
    @Bean
    OrchestratorAdapters orchestratorAdapters(OrchestratorAdapter primary, LlmRegistry registry,
                                              SandboxSettings sandbox, OrchestratorCredentials credentials,
                                              OrchestratorAdapterSettingsService adapterSettings,
                                              ImageAttachmentPolicy imageAttachment,
                                              @Value("${quvi.agent.orchestrator.default:}") String defaultName,
                                              @Value("${quvi.agent.orchestrator.relay-url:}") String relayUrl) {
        String name = defaultName.isBlank() ? SessionCapabilities.wireAdapter(primary.id()) : defaultName;
        // Claude Code·Codex 는 컨테이너 벽 안에서만 자기 도구로 일한다(AGH-I30) — 벽 안에서 서는 어댑터를 주 어댑터 뒤에 둔다.
        List<OrchestratorAdapter> all = new ArrayList<>(List.of(primary,
                ClaudeAdapter.inWall(adapterSettings::claudeSettings, Clock.systemUTC())
                        .withImageAttachments(imageAttachment),
                CodexAdapter.inWall(adapterSettings::codexSettings).withImageAttachments(imageAttachment)));
        boolean relayed = !relayUrl.isBlank();
        return new OrchestratorAdapters(all, name, a -> a == primary
                ? registry.defaultModel().isPresent()
                : sandbox.ownToolsReady() && relayed && credentials.standing(a.id()));
    }

    @Bean
    SessionSettings sessionSettings(AttachedServers servers, LlmRegistry registry) {
        return new SessionSettings(servers,
                () -> registry.defaultModel().map(RegisteredModel::modelName).orElse(null));
    }

    /** 턴이 릴레이로 내는 quring 자신의 도구가 딛는 것들 — 자체 루프의 도구함과 같은 길이고, 다른 MCP 클라이언트에 내는 도구({@link ClientTools})도 같다. */
    @Bean
    RelayTools.Services relayToolServices(OrchestratorContextEdits contextEdits, AuditLogAccess auditLog,
                                          ObjectProvider<OperationTools> operationTools,
                                          ObjectProvider<DesktopLogTools> desktopLogs, ObjectProvider<AreaTools> areaTools,
                                          ObjectProvider<AppSaves> appSaves, ObjectProvider<ReportMoves> reportMoves,
                                          ObjectProvider<AppTransfers> appTransfers, ObjectProvider<TriggerTools> triggerTools,
                                          Accounts accounts, ImageAttachmentPolicy imageAttachment, WebSearch webSearch,
                                          WebPages webPages, TurnCustomContext.Source customContext,
                                          @Value("${quvi.agent.nativeloop.canvas-look-wait-ms:20000}") long canvasLookWaitMs,
                                          @Value("${quvi.agent.nativeloop.canvas-control-wait-ms:10000}") long canvasControlWaitMs,
                                          @Value("${quvi.agent.nativeloop.canvas-control-max-steps:5}") int canvasControlMaxSteps,
                                          @Value("${quvi.agent.nativeloop.save-result-max-rows:50000}") int saveResultMaxRows) {
        return new RelayTools.Services(contextEdits, auditLog, operationTools.getIfAvailable(),
                desktopLogs.getIfAvailable(),
                areaTools.getIfAvailable(), appSaves.getIfAvailable(), reportMoves.getIfAvailable(),
                appTransfers.getIfAvailable(), triggerTools.getIfAvailable(),
                person -> accounts.usable(person).map(a -> a.roles().contains(Role.SYSTEM_ADMIN)).orElse(false),
                imageAttachment, canvasLookWaitMs, canvasControlWaitMs, canvasControlMaxSteps, saveResultMaxRows,
                webSearch, webPages,
                customContext);
    }

    @Bean
    ClientTools clientTools(RelayTools.Services services, Relay relay, TurnCustomContext.Source customContext,
                            Memberships memberships, UserSettingService userSettings, SessionService sessions,
                            SubSessions subSessions, SessionStore store, SubSessionStore links) {
        return new ClientTools(services, relay, new OrchestratorInstructions(customContext, Clock.systemUTC()),
                (person, universe) -> {
                    Memberships.Restrictions r = memberships.restrictions(person, universe);
                    return new ToolRules(r.toolsOff(), r.toolsAsk());
                }, person -> userSettings.zone(new PersonKey(person)),
                (person, name, client, zone) -> new ClientSessionTools(sessions, subSessions, store, links, person, name, client,
                        zone));
    }

    @Bean
    SessionService sessionService(OrchestratorAdapters adapters, SessionStore store, Relay relay,
                                            SessionSettings settings, PersonRuns runs, PersonMcpTokens mcpTokens,
                                            AuditLog audit,
                                            ObjectMapper json, Executor executor,
                                            SessionWorkspaceService files, WorkspaceExtracts extracts,
                                            UserSettingService userSettings, DeploymentLanguage deploymentLanguage,
                                            Accounts accounts, SignedPayloads signed, LlmModels models,
                                            InquiryPurposeHolds purposes, Memberships memberships,
                                            OrchestratorCredentials credentials, OrchestratorAccounts poolAccounts,
                                            ObjectProvider<DeploymentReads> ownReads, ObjectProvider<AppSaves> appSaves,
                                            ObjectProvider<PcRoute.Source> pcRoutes, PersonalServers personalServers,
                                            @Value("${quvi.agent.orchestrator.relay-url:}") String relayUrl,
                                            ObjectProvider<AppTransfers> appTransfers,
                                            RelayTools.Services relayToolServices, TurnCustomContext.Source customContext,
                                            AttachmentLimits attachmentLimits,
                                            @Value("${quvi.agent.session.canvas-max-tabs:0}") int canvasMaxTabs,
                                            Supplier<LlmClient> llm,
                                            @Value("${quvi.agent.nativeloop.follow-ups:true}") boolean followUps,
                                            PersonDirectory directory, ToolScreenStore toolScreens,
                                            ToolResultStore toolResults, AppConfirmationUses confirmationUses,
                                            @Value("${quvi.agent.turn-takeover.enabled:false}") boolean turnTakeover) {
        store.languageOf(person -> userSettings.chosen(new PersonKey(person))
                .getOrDefault(UserSettingService.LANGUAGE, deploymentLanguage.get()));
        SessionService service = new SessionService(adapters.advertised(), store, relay, settings, runs, mcpTokens, audit,
                json, executor, files, extracts, person -> {
                    Map<String, String> choices = new HashMap<>(userSettings.chosen(new PersonKey(person)));
                    choices.putIfAbsent(UserSettingService.LANGUAGE, deploymentLanguage.get());
                    return choices;
                }, new SessionService.Universes() {
                    @Override
                    public List<Long> of(String person) {
                        return accounts.usable(person).map(Account::universeIds).orElse(List.of());
                    }

                    @Override
                    public Long defaultOf(String person) {
                        return accounts.usable(person).map(Account::universeId).orElse(null);
                    }
                });
        // 화면 도구의 물음은 쓰기 확인과 같은 수명이다 — quvi-data 의 물음도 그 안에서 끝난다.
        service.tagging(directory::tagged);
        service.unreachable(person -> memberships.isOff(GroupFeature.MESSAGES, person));
        service.adapters(adapters);
        service.credentials(credentials);
        service.turnTakeover(turnTakeover);
        service.orchestratorRelay(relayUrl.isBlank() ? null : URI.create(relayUrl.trim()));
        // 릴레이로 내는 quring 에만 있는 도구 — 자체 루프의 도구함과 같은 길들이다.
        service.orchestratorInstructions(new OrchestratorInstructions(customContext, Clock.systemUTC()));
        service.relayToolServices(relayToolServices);
        service.toolRules((person, universe) -> {
            Memberships.Restrictions r = memberships.restrictions(person, universe);
            return new ToolRules(r.toolsOff(), r.toolsAsk(), r.serversOff());
        });
        poolAccounts.liveSessions(service::moveOffFullAccount);
        service.pcRoutes(pcRoutes.getIfAvailable());
        service.personalServers(personalServers);
        service.appSaves(appSaves.getIfAvailable());
        service.ownReads(ownReads.getIfAvailable());
        service.toolScreens(toolScreens, toolResults);
        service.appTransfers(appTransfers.getIfAvailable());
        service.attachmentLimits(attachmentLimits);
        service.canvasMaxTabs(canvasMaxTabs);
        service.screenAsks(new ScreenAsks(signed, Clock.systemUTC(), RelaySettings.DEFAULT.confirmationTtl(),
                confirmationUses));
        service.modelChoices(new SessionService.ModelChoices() {
            @Override
            public String accountDefault(String person) {
                return models.accountDefault(person).map(RegisteredModel::id).orElse(null);
            }

            @Override
            public boolean refuses(String person, Long universe, String model) {
                return models.refusesChoice(person, universe, model);
            }

            @Override
            public boolean refusesConversation(String person, Long universe, String model) {
                return models.refusesConversation(person, universe, model);
            }

            @Override
            public String named(String person, Long universe, String orchestrator, String model) {
                return models.namedModel(person, universe, orchestrator, model);
            }
        });
        service.purposes(purposes);
        if (followUps) {
            service.followUps((owner, universe, model) -> (asked, answer, styleSamples, language, workflowId, recorder, then) -> {
                Thread worker = new Thread(() -> then.accept(FollowUpQuestions.ask(
                        models.forConversation(owner, universe, model, null, llm), asked, answer, styleSamples, language,
                        null, workflowId, recorder)), "follow-ups");
                worker.setDaemon(true);
                worker.start();
            });
        }
        return service;
    }

    /** 기본 채팅이 서브 세션을 열고 찾고 말하는 일 — 켠 사람의 기본 채팅에서만 도구가 나온다. */
    @Bean
    SubSessions subSessions(SessionService sessions, SessionStore store, SubSessionStore links,
                            SessionWorkspaceService files, LoopTuning.Source limits, UserSettingService userSettings,
                            DeploymentLanguage deploymentLanguage, RoomService rooms, SessionPcNets pcNets,
                            Accounts accounts, SandboxProfiles sandboxes, ObjectProvider<SessionWaits> waits,
                            SessionWaitStore waitStore, SessionMergeBlocks mergeBlocks, PersonCallStore calls,
                            PhoneCalls phoneCalls, Phones phones, AskOrders askOrders, Asks asks,
                            ObjectProvider<AskCards> askCards, NativeLinks desktopApps, Memberships memberships,
                            PcFileSettings pcFiles, MessageReactionStore reactions,
                            @Value("${quvi.agent.call.answer-wait-ms:5000}") long callWaitMs) {
        SubSessions subSessions = new SubSessions(sessions, store, links, waitStore, files, limits, pcNets,
                mergeBlocks, reactions, person -> {
            Map<String, String> choices = new HashMap<>(userSettings.chosen(new PersonKey(person)));
            choices.putIfAbsent(UserSettingService.LANGUAGE, deploymentLanguage.get());
            return choices;
        });
        sessions.afterSaid(subSessions::heard);
        store.wordsOfAgent(text -> SubSessionMessages.ofAgent(text) || SubSessionMessages.originOf(text) != null
                || LimitContinuation.isWords(text));
        store.wordsOfAnswer(SubSessionMessages::answers);
        sessions.clientMarks(new SessionService.ClientMarks() {
            @Override
            public void mark(String sessionId, String client) {
                links.setClient(sessionId, client);
            }

            @Override
            public boolean marked(String sessionId) {
                return links.client(sessionId) != null;
            }
        });
        sessions.desktopLinked(desktopApps::isLinkedAnywhere);
        sessions.sessionToolset(new LookAtScreenTools(new AnswerCardTools(new CallHumanTools(new MergeBlockTools(new AskOrderTools(new WaitTools(new AccountCardTools(new RoomMessageTools(
                new DefaultChatTools(subSessions, sessions, store, links, rooms, Clock.systemUTC(),
                        new SessionChanges(sessions, sandboxes)), rooms, sessions, accounts),
                person -> memberships.isOff(GroupFeature.ANNOUNCEMENTS, person)), waits::getObject),
                askOrders, asks, askCards::getObject, waits::getObject, sessions),
                mergeBlocks, sessions), subSessions, sessions, store, calls, Duration.ofMillis(callWaitMs), phoneCalls, phones),
                store, subSessions::messages),
                id -> store.members(id).stream().filter(SessionStore.Member::isPerson).count() > 1, desktopApps::isLinkedAnywhere,
                () -> pcFiles.get().hideWindowNames(), subSessions::messages));
        return subSessions;
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    SubSessionReports subSessionReports(SubSessions subSessions, SessionService sessions, SessionStore store,
                                        SubSessionStore links, SessionWorkspaceService files,
                                        SubSessionReports.Exclusive oneAtATime, DeploymentLicense license,
                                        InstanceRole role,
                                        @Value("${quvi.agent.sub-session.poll-ms:15000}") long pollMs,
                                        @Value("${quvi.agent.sub-session.gather-ms:2000}") long gatherMs,
                                        @Value("${quvi.agent.sub-session.idle-tell-hours:24}") int idleTellHours) {
        SubSessionReports reports = new SubSessionReports(subSessions, sessions, store, links, files,
                oneAtATime, () -> license.serving() && role.opensTurns(), pollMs, gatherMs, idleTellHours);
        store.watchTurns(reports);
        store.whenUnanswered(reports);
        sessions.afterSaid(reports::personSpoke);
        return reports;
    }

    /** 다른 사람의 에이전트가 Ask Order 로 물은 카드. */
    @Bean
    AskCards askCards(Asks asks, SubSessions subSessions, SessionService sessions, SessionStore store, Accounts accounts) {
        AskCards cards = new AskCards(asks, subSessions, sessions, store, accounts);
        sessions.askCards(cards);
        return cards;
    }

    /** Ask Order 로 물은 결정 — 받는 사람이 자기 권한으로 서버의 도구를 부른다. */
    @Bean
    AskDecisions askDecisions(Asks asks, AskOrders orders, AskCards cards, SessionService sessions, SubSessions subSessions,
                              SignedPayloads signed) {
        return new AskDecisions(asks, orders, cards, sessions, subSessions, signed,
                RelaySettings.DEFAULT.confirmationTtl());
    }

    /** 대화가 등록해 두고 기다리는 바깥의 일 — 등록한 대화의 다음 턴으로 전한다. */
    @Bean(initMethod = "start", destroyMethod = "stop")
    SessionWaits sessionWaits(SessionWaitStore waits, WaitSource source, SubSessions subSessions, SessionService sessions,
                              SessionStore store, TriggerTurns turns, SubSessionReports.Exclusive oneAtATime,
                              DeploymentLicense license, InstanceRole role, Asks asks, AskCards cards, RoomService rooms,
                              @Value("${quvi.agent.wait.tick-ms:15000}") long tickMs,
                              @Value("${quvi.agent.wait.default-days:7}") int defaultDays,
                              @Value("${quvi.agent.wait.max-per-conversation:0}") int maxPerConversation) {
        return new SessionWaits(waits, source, subSessions, sessions, store, turns, oneAtATime,
                () -> license.serving() && role.opensTurns(),
                new SessionWaits.Limits(defaultDays, maxPerConversation), tickMs, asks, cards, rooms);
    }

    // 두 배달(서브 세션의 소식·기다리던 일)이 하나를 나눠 쓴다 — 같은 대화에 함께 턴을 열지 않는다.
    @Bean
    SubSessionReports.Exclusive oneAtATime(ObjectProvider<LeaseService> provider) {
        LeaseService leases = provider.getIfAvailable();
        if (leases != null) {
            return (key, work) -> leases.runExclusive(key, REPORT_LEASE_SECONDS, work);
        }
        // 인스턴스가 하나인 배포 — 사람의 말과 주기가 같은 줄을 함께 전하지 않게만 한다.
        Set<String> held = ConcurrentHashMap.newKeySet();
        return (key, work) -> {
            if (!held.add(key)) {
                return false;
            }
            try {
                work.run();
            } finally {
                held.remove(key);
            }
            return true;
        };
    }

    @Bean
    AccountDeletions defaultChatDeletions(SubSessionStore links) {
        return links::forgetDefaultChat;
    }

    /** 한도로 멈춘 대화를 1분 뒤 다른 계정에서 이어 간다 — 정리를 도는 인스턴스 하나만 한다(AGH-I21a). */
    @Bean
    Sweeper limitContinuation(SessionStore store, SessionService sessions, OrchestratorCredentials credentials,
                              DeploymentLanguage deploymentLanguage, InstanceRole role) {
        return new LimitContinuation(store, sessions, credentials, deploymentLanguage::get, role::opensTurns,
                Clock.systemUTC());
    }

    @Bean
    SilenceWatch silenceWatch(SessionService sessions,
                              @Value("${quvi.agent.orchestrator.silence-timeout-minutes:15}") long minutes) {
        if (minutes <= 0) {
            throw new IllegalStateException("quvi.agent.orchestrator.silence-timeout-minutes is a positive number of minutes");
        }
        return new SilenceWatch(sessions, Duration.ofMinutes(minutes));
    }

    @Bean
    RestWatch restWatch(SessionService sessions, @Value("${quvi.agent.orchestrator.rest-minutes:15}") long minutes) {
        if (minutes <= 0) {
            throw new IllegalStateException("quvi.agent.orchestrator.rest-minutes is a positive number of minutes");
        }
        return new RestWatch(sessions, Duration.ofMinutes(minutes));
    }

    /** 서버가 다시 떠 끊긴 턴을 이어 간다 — 정리를 도는 인스턴스 하나만 한다(AGH-I21b). */
    @Bean
    RestartContinuation restartContinuation(SessionStore store, SessionService sessions, SubSessionReports reports,
                                            TriggerTurns triggerTurns, SubSessionReports.Exclusive oneAtATime,
                                            DeploymentLanguage deploymentLanguage, InstanceRole role,
                                            @Value("${quvi.agent.restart-continuation.enabled:true}") boolean enabled) {
        RestartContinuation continuation = new RestartContinuation(store, sessions, deploymentLanguage::get,
                oneAtATime, role::opensTurns, enabled, Clock.systemUTC());
        reports.toBeContinued(continuation::awaits);
        triggerTurns.toBeContinued(continuation::awaits);
        return continuation;
    }

    @Bean(destroyMethod = "stop")
    @ConditionalOnExpression(SHARED)
    TurnPlace turnPlace(InstanceRole role, LeaseService leases, SessionStore store, AgentInstance self, PeerForward peers,
                        ObjectMapper json, SessionService sessions,
                        @Value("${quvi.agent.instance-key:}") String key,
                        @Value("${quvi.agent.coordination.heartbeat-ms:15000}") long heartbeatMs) {
        if (key.isBlank()) {
            throw new IllegalStateException("QUVI_AGENT_INSTANCE_ADDRESS needs QUVI_AGENT_INSTANCE_KEY: the instances "
                    + "speak to each other with it");
        }
        TurnPlace place = new TurnPlace(role, leases, store, self, peers, json, key.strip());
        sessions.place(place);
        place.watch(sessions::stopTurnsCutElsewhere, heartbeatMs);
        return place;
    }

    @Bean
    @ConditionalOnExpression(SHARED)
    FilterRegistrationBean<ForwardFilter> forwardFilter(InstanceRole role, AgentInstance self, PeerForward peers,
                                                        SessionService sessions, TurnPlace place,
                                                        List<RequestOwner> owners, ObjectMapper json) {
        FilterRegistrationBean<ForwardFilter> filter = new FilterRegistrationBean<>(
                new ForwardFilter(role, self, peers, sessions, place, owners, json));
        // License 의 거절(맨 앞) 뒤, 본문을 읽는 모든 것의 앞.
        filter.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return filter;
    }

    @Bean(destroyMethod = "stop")
    PhoneCalls phoneCalls(Phones phones, PersonCallStore calls,
                          @Value("${quvi.agent.call.answer-wait-ms:5000}") long callWaitMs) {
        return new PhoneCalls(phones, calls, callWaitMs);
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    PhoneWatch phoneWatch(SubSessions subSessions, SessionService sessions, SessionStore store, PersonCallStore calls,
                          PhoneStore phoneStore, Phones phones, DeploymentLicense license,
                          @Value("${quvi.agent.push.refresh-ms:30000}") long refreshMs,
                          @Value("${quvi.agent.push.grace-ms:4000}") long graceMs) {
        PhoneWatch watch = new PhoneWatch(subSessions, sessions, store, calls, phoneStore, phones, license::serving,
                Clock.systemUTC(), refreshMs, graceMs);
        phones.onlyWhat(watch::stands);
        return watch;
    }

    /** 앱이 대화에 넣는 알림 — 아무도 거두지 않은 원격 호출의 결과와 거절(RD-I12). */
    @Bean
    AppNotices appNotices(SessionService sessions) {
        return (sessionId, owner, text) -> sessions.tellAsApp(sessionId, owner, text);
    }

    /** 데스크톱 앱이 받아 둔 새 버전을 오래 설치하지 못한 것을 기본 채팅에 알린다. */
    @Bean(destroyMethod = "stop")
    UpdateWaitNotice updateWaitNotice(SubSessions subSessions, SubSessionStore links, SessionService sessions,
                                      PersonLanguage languages) {
        return new UpdateWaitNotice(subSessions, links, sessions::tellAsApp, languages::of);
    }

    /** Conversation Trigger 가 주인의 이름으로 대화를 여는 문 — 사람이 대화를 여는 길과 같은 서비스를 지난다. */
    @Bean
    TriggerTurns triggerTurns(SessionService sessions, SessionStore store, SessionWaitStore waits,
                              SessionMergeBlocks mergeBlocks, SystemWords words) {
        return new TriggerTurns(sessions, store, waits, mergeBlocks, words);
    }

    @Bean
    SystemWords systemWords(SessionService sessions, SessionStore store, SubSessions subSessions, PersonCallStore calls,
                            PhoneCalls phoneCalls) {
        return new SystemWords(sessions, store, subSessions, calls, phoneCalls);
    }

    /** 가득 찬 Claude 계정의 일을 System Admin 에게 말한다(AGH-I34) — 인스턴스들이 말했다는 표시를 나눠 쓴다. */
    @Bean
    FullAccountNotices fullAccountNotices(ClaudeUsage usage, SystemAdminWords admins, ObjectProvider<LeaseService> provider) {
        LeaseService leases = provider.getIfAvailable();
        Clock clock = Clock.systemUTC();
        FullAccountNotices notices = new FullAccountNotices(leases == null ? FullAccountNotices.Told.inMemory(clock)
                : FullAccountNotices.Told.sharedBy(leases), admins, clock);
        usage.notices(notices);
        return notices;
    }

    @Bean
    SystemAdminWords systemAdminWords(SystemWords words, Accounts accounts, UserSettingService userSettings,
                                      DeploymentLanguage deploymentLanguage) {
        return new SystemAdminWords(words, accounts, person -> userSettings.chosen(new PersonKey(person))
                .getOrDefault(UserSettingService.LANGUAGE, deploymentLanguage.get()));
    }

    @Bean
    CanvasFrames canvasFrames() {
        return new CanvasFrames(Clock.systemUTC());
    }

    @Bean
    RoomService roomService(RoomStore rooms, SessionStore store, SessionService sessions, Accounts accounts,
                            Memberships memberships, Groups groups, Permissions permissions, SystemAdmins admins,
                            RoomSettings settings, RoomFiles files, SessionWorkspaceService workspace,
                            AttachmentLimits attachmentLimits, AuditLog audit, Branding branding, PersonDirectory directory,
                            SessionWaitStore waits, MessageReactionStore reactions) {
        return new RoomService(rooms, store, sessions, accounts, memberships, groups, permissions, admins, settings,
                files, workspace, attachmentLimits, audit, branding, directory, waits, reactions);
    }

    /** 공지방의 참가자 줄을 Group 에 맞추는 주기 — 읽을 수 있는지는 그 순간의 Group 이 정하고, 이것은 안 읽은 사람 수와 인원수를 맞춘다. */
    @Bean
    Sweeper noticeRoomSync(RoomService rooms) {
        return new Sweeper() {
            @Override
            public String name() {
                return "notice-room-sync";
            }

            @Override
            public int sweep() {
                return rooms.syncNotices();
            }
        };
    }
}
