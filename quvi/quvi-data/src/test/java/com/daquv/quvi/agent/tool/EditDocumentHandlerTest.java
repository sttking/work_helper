package com.daquv.quvi.agent.tool;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.document.DocumentVersions;
import com.daquv.quvi.service.sl.VersionWriteGuard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장된 Document 항목과 같은 이름·설명을 쓰는 EditDocument 는 아무것도 쓰지 않고
 * {@code NO_OP_EDIT}(success:false) 로 거부하며 저장된 이름·설명을 echo 한다. 잘못된 인자로 답하면 agent 는 인자를 고치려
 * 들 뿐, 제출이 이미 저장본과 같다는 것을 견줘 볼 수 없다.
 *
 * Rule: MSF-C14
 */
class EditDocumentHandlerTest {

    private static final long UNIVERSE = 1L;
    private static final long BRANCH = 200L;
    private static final String NAME = "반품 정책";
    private static final String DESCRIPTION = "반품 기간과 예외";

    private final DocumentEntryRepository entryRepository = mock(DocumentEntryRepository.class);

    @Test
    @DisplayName("저장본과 같은 쓰기는 NO_OP_EDIT 로 거부하고 저장된 이름·설명을 돌려준다")
    void sameNameAndDescriptionIsRejectedAsNoOpWithStoredValues() throws Exception {
        String result = handler().execute(state(), "EditDocument",
                Map.of("name", NAME, "newName", NAME, "description", DESCRIPTION));

        assertThat(result).contains("\"success\":false").contains(ToolResponse.NO_OP_EDIT)
                .contains("--- current name ---\\n" + NAME)
                .contains("--- current description ---\\n" + DESCRIPTION)
                .doesNotContain(ToolResponse.INVALID_ARGUMENT);
        verify(entryRepository, never()).save(any());
    }

    private EditDocumentHandler handler() {
        Document document = Document.builder().universeId(UNIVERSE).name("doc#1").build();
        ReflectionTestUtils.setField(document, "documentId", 7L);
        document.updateRawHash("h1");
        DocumentEntry written = DocumentEntry.builder().universeId(UNIVERSE).versionId(BRANCH).documentId(7L)
                .name(NAME).description(DESCRIPTION).baseHash("h1").build();

        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentEntries entries = mock(DocumentEntries.class);
        when(entries.of(eq(UNIVERSE), eq(BRANCH), any()))
                .thenReturn(List.of(new DocumentEntries.Effective(document, written)));
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user-1")).thenReturn(UNIVERSE);

        return new EditDocumentHandler(new DocumentEntryService(documents, entryRepository, entries, versions,
                mock(VersionWriteGuard.class)), settings, null, null);
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId("user-1");
        state.setVersionId(BRANCH);
        return state;
    }
}
