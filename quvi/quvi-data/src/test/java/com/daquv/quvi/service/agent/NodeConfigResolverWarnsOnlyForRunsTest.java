package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.tool.NativeToolDefaults;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 (#2551) Branch 의 node 목록 화면과 context 미리보기를 열 때마다 풀리지 않은 prompt·도구
 * 이름마다 WARN 이 남아, 실행이 도구를 실제로 떨군 줄과 화면 조회가 log 에서 구분되지 않았다. 화면의 읽기는 DEBUG 로,
 * 실행의 resolve 는 WARN 으로 남긴다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class NodeConfigResolverWarnsOnlyForRunsTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;
    private static final NodeType TOOL_NODE =
            Arrays.stream(NodeType.values()).filter(NodeType::isToolCalling).findFirst().orElseThrow();

    private final NodeConfigRepository nodeConfigRepository = mock(NodeConfigRepository.class);
    private final DefaultNodeConfigSeeder seeder = mock(DefaultNodeConfigSeeder.class);
    private final ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
    private NodeConfigResolver resolver;
    private Logger logger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        when(versionResolver.mainOf(UNIVERSE_ID)).thenReturn(MAIN);
        when(nodeConfigRepository.findByVersionId(BRANCH)).thenReturn(List.of(staleNode()));
        when(seeder.buildDefault(anyLong(), any(), anyLong(), any(), any())).thenAnswer(inv -> NodeConfig.builder()
                .universeId(inv.getArgument(0)).nodeType(inv.getArgument(1)).versionId(inv.getArgument(2)).build());
        resolver = new NodeConfigResolver(
                nodeConfigRepository, mock(LayerVersionRepository.class), seeder, mock(PromptService.class),
                mock(ToolService.class), mock(ResponseFormatService.class), mock(McpToolService.class),
                versionResolver, mock(WiringVersioning.class), mock(ToolTuningService.class), new NativeToolDefaults());

        logger = (Logger) LoggerFactory.getLogger(NodeConfigResolver.class);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
    }

    @Test
    void runResolveOfABranchWarnsForEachUnresolvedPromptAndTool() {
        resolver.resolve(UNIVERSE_ID, BRANCH);

        assertThat(unresolvedLevels()).containsExactlyInAnyOrder(Level.WARN, Level.WARN);
    }

    @Test
    void nodeListOfABranchLogsUnresolvedPromptAndToolOnlyAtDebug() {
        resolver.resolveForView(UNIVERSE_ID, BRANCH);

        assertThat(unresolvedLevels()).isNotEmpty().containsOnly(Level.DEBUG);
    }

    @Test
    void contextPreviewLogsUnresolvedPromptAndToolOnlyAtDebug() {
        resolver.resolveOne(staleNode(), BRANCH);

        assertThat(unresolvedLevels()).isNotEmpty().containsOnly(Level.DEBUG);
    }

    private List<Level> unresolvedLevels() {
        return appender.list.stream()
                .filter(e -> e.getMessage().startsWith("Prompt not found") || e.getMessage().startsWith("Tool not found"))
                .map(ILoggingEvent::getLevel)
                .toList();
    }

    private static NodeConfig staleNode() {
        NodeConfig nc = NodeConfig.builder()
                .universeId(UNIVERSE_ID)
                .versionId(BRANCH)
                .nodeType(TOOL_NODE)
                .contextName("retired context")
                .systemPromptDescription("retired prompt")
                .build();
        nc.setToolNameList(List.of("RetiredTool"));
        return nc;
    }
}
