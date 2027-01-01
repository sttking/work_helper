package com.daquv.quvi.service.agentcustomcontext;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import com.daquv.quvi.agent.common.skill.SkillCatalog;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import com.daquv.quvi.service.federation.AssemblyFunctionCall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 제품 skill 은 seed manifest 에서 빠짐없이 읽히고, 그것을 지목한 agent 에만 선다.
 *
 * <p>읽기가 실패하면 로더는 조용히 "제품 skill 없음" 으로 돈다 — 운영에서는 목록에서 skill 이 사라질 뿐
 * 아무 오류도 없으니, 깨진 manifest·빈 본문·겹치는 이름은 여기서 잡혀야 한다.
 *
 * Rule: ACC-I5e, CTX-I5
 */
class ProductSkillsTest {

    private static final String KO = SeedPromptLanguage.KOREAN;

    @Test
    void everyManifestEntry_loadsWithABody() {
        List<Skill> all = ProductSkills.all(KO);

        assertThat(all).as("manifest 를 못 읽으면 비어서 돈다").isNotEmpty();
        Set<String> names = new HashSet<>();
        for (Skill s : all) {
            assertThat(s.name()).isNotBlank();
            assertThat(s.when()).as("%s 의 적용 조건 — 이 문장만으로 로드가 정해진다", s.name()).isNotBlank();
            assertThat(s.body()).as("%s 의 본문", s.name()).isNotBlank();
            assertThat(s.isProduct()).isTrue();
            assertThat(names.add(s.name().trim().toLowerCase(Locale.ROOT)))
                    .as("이름이 곧 Skill 의 인자라 겹치면 어느 쪽인지 가를 수 없다: %s", s.name()).isTrue();
        }
    }

    @Test
    void theAgent_hasTheCodeMappingAndGoldSqlSkills() {
        assertThat(ProductSkills.forAgent(AgentType.BOT, KO)).extracting(Skill::name)
                .contains("Code Mapping 진단·작성", "Gold SQL 작성");
        assertThat(ProductSkills.forAgent(AgentType.NL2SQL, KO)).extracting(Skill::name)
                .as("운영 절차가 질의 agent 에 실리면 다른 일에 대한 지시가 된다")
                .doesNotContain("Code Mapping 진단·작성", "Gold SQL 작성");
    }

    @Test
    void orchestrator_hasTheReportAndChartSkill() {
        assertThat(ProductSkills.forAgent(AgentType.ORCHESTRATOR, KO)).extracting(Skill::name)
                .contains("보고서·차트 만들기", "데이터 분석·예측");
        assertThat(ProductSkills.forAgent(AgentType.BOT, KO)).extracting(Skill::name)
                .as("화면을 쓰는 절차는 데이터 표면과 작업 공간이 있는 Orchestrator 의 것이다")
                .doesNotContain("보고서·차트 만들기");
    }

    @Test
    void sqlAgent_hasTheAnalysisFunctionsAndFederationQuerySkills() {
        assertThat(ProductSkills.forAgent(AgentType.NL2SQL, KO)).extracting(Skill::name)
                .contains("Analysis Functions", "Federation Query", "Document Search");
        assertThat(ProductSkills.forAgent(AgentType.ORCHESTRATOR, KO)).extracting(Skill::name)
                .as("데이터 표면이 밖의 agent 에게 내는 skill 은 함수·Federation 절차를 갖고 Document Search 는 갖지 않는다")
                .contains("Analysis Functions", "Federation Query")
                .doesNotContain("Document Search");
    }

    /** 도구 설명이 사용법을 skill 로 넘겼으니, 이름이 어긋나면 agent 는 있지도 않은 skill 을 찾는다. 도구 설명은 영어 하나라 모든 판이 그 이름이다. */
    @Test
    void executeSqlToolDescription_namesTheSkillsThatCarryItsUsage() throws IOException {
        String tools = new String(new ClassPathResource("seed/tools.yaml").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        int from = tools.indexOf("  - name: ExecuteSql\n");
        String executeSql = tools.substring(from, tools.indexOf("    defaultIn:", from));

        for (String skill : List.of("Analysis Functions", "Federation Query")) {
            assertThat(executeSql).as("ExecuteSql 설명이 가리키는 skill").contains("skill " + skill);
            for (String language : SeedPromptLanguage.SUPPORTED) {
                assertThat(ProductSkills.forAgent(AgentType.NL2SQL, language)).extracting(Skill::name)
                        .as("가리킨 skill 이 %s 판의 질의 agent 에 실려야 당겨진다", language).contains(skill);
            }
        }
    }

    /** Document Query 가 없는 배포도 매 질문에 싣는 도구 설명에는 문서 함수가 한 줄도 없고, 목록 한 줄이 유일한 길잡이다. */
    @Test
    void executeSqlToolDescription_carriesNothingAboutTheDocumentFunctions() throws IOException {
        String tools = new String(new ClassPathResource("seed/tools.yaml").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        int from = tools.indexOf("  - name: ExecuteSql\n");
        String executeSql = tools.substring(from, tools.indexOf("    defaultIn:", from));

        assertThat(executeSql).doesNotContain("DOCUMENT_SEARCH", "DOCUMENT_READ", "Document Search");
        for (String language : SeedPromptLanguage.SUPPORTED) {
            assertThat(ProductSkills.forAgent(AgentType.NL2SQL, language)).extracting(Skill::name)
                    .as("%s 판의 질의 agent 목록에 Document Search 한 줄이 있다", language).contains("Document Search");
        }
    }

    /** 함수를 옮기거나 이름을 바꾸면 skill 본문이 없는 함수를 가르치게 된다. */
    @Test
    void analysisFunctionsSkill_namesEveryFitFunction() {
        for (String language : SeedPromptLanguage.SUPPORTED) {
            Skill skill = ProductSkills.forAgent(AgentType.NL2SQL, language).stream()
                    .filter(s -> s.name().equals("Analysis Functions")).findFirst().orElseThrow();

            assertThat(skill.body()).as("%s 판", language).contains(AssemblyFunctionCall.LOGISTIC_FIT,
                    AssemblyFunctionCall.LINEAR_FIT, AssemblyFunctionCall.COX_FIT, AssemblyFunctionCall.KMEANS_FIT);
        }
    }

    @Test
    void anEntryStandsOnlyAtTheAgentsItNames_andOneNamingNoneStandsNowhere() throws IOException {
        List<ProductSkills.Entry> edition = parse("""
                skills:
                  - name: 지목한 절차
                    when: 언제나
                    agentTypes: [BOT]
                    file: skills/a.md
                  - name: 아무도 지목하지 않은 절차
                    when: 언제나
                    file: skills/b.md
                """, KO, Map.of("seed/skills/a.md", "본문 a", "seed/skills/b.md", "본문 b"));

        assertThat(ProductSkills.forAgent(edition, AgentType.BOT)).extracting(Skill::name)
                .containsExactly("지목한 절차");
        for (AgentType type : AgentType.values()) {
            assertThat(ProductSkills.forAgent(edition, type)).extracting(Skill::name)
                    .doesNotContain("아무도 지목하지 않은 절차");
        }
        assertThat(edition.get(0).skill().nodes()).as("nodes 생략 = 그 agent 의 node 전부").isNull();
    }

    // 깨진 항목 하나를 건너뛰고 나머지를 돌려주면 그 skill 만 목록에서 조용히 사라진다.
    @Test
    void aBrokenEntryRefusesTheWholeManifest() {
        Map<String, String> bodies = Map.of("seed/skills/a.md", "본문 a");

        assertThatThrownBy(() -> parse("""
                skills:
                  - name: 절차
                    when: 언제나
                    agentTypes: [NO_SUCH_AGENT]
                    file: skills/a.md
                """, KO, bodies)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("NO_SUCH_AGENT");
        assertThatThrownBy(() -> parse("""
                skills:
                  - name: 본문 있는 절차
                    when: 언제나
                    agentTypes: [BOT]
                    file: skills/a.md
                  - name: 본문 없는 절차
                    when: 언제나
                    agentTypes: [BOT]
                    file: skills/missing.md
                """, KO, bodies)).isInstanceOf(IllegalStateException.class).hasMessageContaining("seed/skills/missing.md");
    }

    @Test
    void aLoadFailureAtRuntimeMeansNoProductSkills() {
        assertThat(ProductSkills.orNone(KO, () -> {
            throw new IllegalStateException("깨진 manifest");
        })).isEmpty();
    }

    static List<ProductSkills.Entry> parse(String yaml, String language, Map<String, String> bodies)
            throws IOException {
        Function<String, String> reader = location -> {
            String body = bodies.get(location);
            if (body == null) {
                throw new IllegalStateException(location + " 이 없다");
            }
            return body;
        };
        return ProductSkills.parse(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), language, reader);
    }

    /** 제품 것이 소유자 것보다 앞에 자기 묶음으로 선다. */
    @Test
    void catalog_listsProductSkillsFirst() {
        String block = SkillCatalog.block(SkillCatalogs.lines(List.of(
                new Skill("우리 절차", "언제나", "본문", AgentCustomContextOwnerType.UNIVERSE),
                Skill.product("제품 절차", "가끔", "본문"))));

        assertThat(block.indexOf("## Product skills")).isLessThan(block.indexOf("- 제품 절차"));
        assertThat(block.indexOf("- 제품 절차")).isLessThan(block.indexOf("## Organization skills"));
    }
}
