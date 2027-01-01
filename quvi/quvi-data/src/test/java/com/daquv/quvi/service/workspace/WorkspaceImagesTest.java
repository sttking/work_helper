package com.daquv.quvi.service.workspace;

import com.daquv.quvi.service.workspace.ReadBudgets;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.workspace.WorkspaceImages;
import com.daquv.quvi.agent.common.tool.workspace.BashHandler;
import com.daquv.quvi.fileextract.FileTextExtractor;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ImagePart;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 올린 그림은 셸의 view 로, 모델이 그림을 받을 때만 보이고, 보일 때는 tool 결과가 아니라 그 뒤의 user 메시지로
 *          간다. 그림은 그 turn 에만 산다 — 다음 turn 의 seed 와 대화 저장소에는 자리표시 글만 남는다(글만 담는
 *          저장소에 바이너리가 들어가지 않는다).
 *

 */
class WorkspaceImagesTest {

    @TempDir
    Path root;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0};

    private final ObjectMapper json = new ObjectMapper();

    private AgentState state(boolean imageInput) {
        AgentState s = new AgentState();
        s.setUserId("op");
        s.setSessionId("s-1");
        s.setImageInput(() -> imageInput);
        return s;
    }

    private Map<?, ?> view(AgentState s, String name) throws Exception {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        ws.put("op", "s-1", name, PNG);
        BashHandler<AgentState> h = new BashHandler<>(ws, new WorkspaceExtracts(new FileTextExtractor()),
                new ReadBudgets().readBudget(0.25));
        return json.readValue(h.execute(s, "Bash", Map.of("command", "view '" + name + "'")), Map.class);
    }

    @Test
    void aModelThatTakesImagesGetsTheImageAsTheNextMessage() throws Exception {
        AgentState s = state(true);

        Map<?, ?> r = view(s, "chart.png");

        assertThat(exitCode(r)).isZero();
        assertThat(String.valueOf(r)).doesNotContain("iVBOR");   // 결과 글에 그림이 실리지 않는다
        List<ConversationMessage> followUps = s.drainFollowUpMessages();
        assertThat(followUps).singleElement().satisfies(m -> {
            assertThat(m.getRole()).isEqualTo("user");
            assertThat(m.getParts()).anySatisfy(p -> assertThat(p).isInstanceOf(ImagePart.class));
        });
        assertThat(s.drainFollowUpMessages()).as("꺼내면 비워진다").isEmpty();
    }

    @Test
    void aModelThatDoesNotTakeImagesIsToldSo_andNothingFollows() throws Exception {
        AgentState s = state(false);

        Map<?, ?> r = view(s, "chart.png");

        assertThat(exitCode(r)).isNotZero();
        assertThat(String.valueOf(r)).contains("does not take images");
        assertThat(s.drainFollowUpMessages()).isEmpty();
    }

    @Test
    void formatsModelsDoNotTakeAreRefused() throws Exception {
        AgentState s = state(true);

        Map<?, ?> r = view(s, "diagram.svg");

        assertThat(exitCode(r)).isNotZero();
        assertThat(s.drainFollowUpMessages()).isEmpty();
    }

    @Test
    void theNextTurnSeesOnlyThePlaceholder() {
        ConversationMessage shown = WorkspaceImages.followUp("chart.png", "image/png", PNG);
        ConversationMessage plain = ConversationMessage.user("hello");

        List<ConversationMessage> seed = WorkspaceImages.strip(List.of(plain, shown));

        assertThat(seed.get(0)).isSameAs(plain);
        assertThat(seed.get(1).getParts()).isNullOrEmpty();
        assertThat(seed.get(1).getContent()).contains("chart.png").contains("view");
    }

    // 그림을 ReadFile 이 열던 때 저장된 대화의 자리표시도 turn 도중 붙은 것으로 읽혀야 한다 — 사람 말로 세면 turn 이 갈린다.
    @Test
    void aPlaceholderSavedWhenReadFileOpenedImagesIsStillRecognised() {
        ConversationMessage old = ConversationMessage.user("[Image 'chart.png' was shown here — it is not kept after this turn; ReadFile it again to look]");

        assertThat(WorkspaceImages.isShown(old)).isTrue();
        assertThat(WorkspaceImages.isShown(ConversationMessage.user("chart.png 를 다시 봐 줘"))).isFalse();
    }

    private static int exitCode(Map<?, ?> r) {
        assertThat(r.get("success")).isEqualTo(true);
        return ((Number) ((Map<?, ?>) r.get("data")).get("exitCode")).intValue();
    }
}
