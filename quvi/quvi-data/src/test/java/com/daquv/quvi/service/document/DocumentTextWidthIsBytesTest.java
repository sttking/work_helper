package com.daquv.quvi.service.document;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentEntryRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — Document Query 와 Document 의 이름·설명 폭은 글자가 아니라 UTF-8 바이트로 잰다. Oracle 은
 * {@code VARCHAR2(n)} 을 바이트로 재서, 글자 수 안에 든 한글 이름이 Oracle 배포에서만 저장 때 DB 오류로 떨어진다.
 */
class DocumentTextWidthIsBytesTest {

    private static final long UNIVERSE = 1L;
    private static final long BRANCH = 200L;
    private static final long DOCUMENT = 7L;

    // 70자 — 글자로는 200 안이지만 UTF-8 로는 210 바이트다.
    private static final String NAME_OVER_200_BYTES = "가".repeat(70);

    @Test
    @DisplayName("글자 수로는 폭 안이어도 UTF-8 바이트로 넘는 Document Query 이름은 거절한다")
    void documentQueryNameIsMeasuredInBytes() {
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        DocumentQueryService service = new DocumentQueryService(mock(DocumentQueryRepository.class),
                mock(DocumentSet.class), mock(DocumentEntries.class), versions, mock(VersionWriteGuard.class),
                mock(UniverseSourceRepository.class), mock(UniverseService.class), mock(TextStoreService.class),
                mock(DesignatedOperator.class), mock(DocumentQueryReader.class), mock(DocumentQueryWarnings.class),
                mock(DocumentMaskingGuard.class), mock(DocumentReconcileService.class),
                mock(PlatformTransactionManager.class), 100);

        assertThatThrownBy(() -> service.create(UNIVERSE, BRANCH, new DocumentQueryDtos.SaveRequest(
                NAME_OVER_200_BYTES, "공지 본문", "SELECT 1", 100L, null, null), "editor"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("바이트");
    }

    @Test
    @DisplayName("글자 수로는 폭 안이어도 UTF-8 바이트로 넘는 Document 이름은 거절한다")
    void documentNameIsMeasuredInBytes() {
        assertThatThrownBy(() -> entryService().write(UNIVERSE, BRANCH, DOCUMENT, null, NAME_OVER_200_BYTES,
                null, "editor"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("바이트");
    }

    @Test
    @DisplayName("글자 수로는 폭 안이어도 UTF-8 바이트로 넘는 Document 설명은 거절한다")
    void documentDescriptionIsMeasuredInBytes() {
        // 400자 — 글자로는 1000 안이지만 UTF-8 로는 1200 바이트다.
        assertThatThrownBy(() -> entryService().write(UNIVERSE, BRANCH, DOCUMENT, null, null,
                "나".repeat(400), "editor"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("바이트");
    }

    private static DocumentEntryService entryService() {
        Document document = Document.builder().universeId(UNIVERSE).name("doc#1").build();
        ReflectionTestUtils.setField(document, "documentId", DOCUMENT);
        DocumentRepository documents = mock(DocumentRepository.class);
        when(documents.findById(DOCUMENT)).thenReturn(Optional.of(document));
        DocumentEntries entries = mock(DocumentEntries.class);
        when(entries.of(eq(UNIVERSE), eq(BRANCH), any()))
                .thenReturn(List.of(new DocumentEntries.Effective(document, null)));
        DocumentVersions versions = mock(DocumentVersions.class);
        when(versions.resolve(anyLong(), any())).thenReturn(BRANCH);
        return new DocumentEntryService(documents, mock(DocumentEntryRepository.class), entries, versions,
                mock(VersionWriteGuard.class));
    }
}
