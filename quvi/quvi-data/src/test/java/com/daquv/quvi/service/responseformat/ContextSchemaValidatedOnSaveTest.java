package com.daquv.quvi.service.responseformat;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.ResponseFormatUpdateRequestDto;
import com.daquv.quvi.dto.context.ToolUpdateRequestDto;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.service.tool.ToolManagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 응답 형식의 schema 와 tool 의 parameters 는 저장 때 JSON Schema 로 검사된다. 실행 때 읽지 못하는 schema 는
 * node 가 response_format 없이 조용히 돌게 만들었다 — 그 version 의 모든 질문에서 원인 없이 구조화 파싱이 무너진다.
 */
class ContextSchemaValidatedOnSaveTest {

    private static final Long VERSION = 7L;

    private ResponseFormatMainRepository rfRepo;
    private ResponseFormatManagementService responseFormats;
    private ToolMainRepository toolRepo;
    private ToolManagementService tools;

    @BeforeEach
    void setUp() {
        ContextVersionResolver resolver = mock(ContextVersionResolver.class);
        when(resolver.resolve(any())).thenReturn(VERSION);
        rfRepo = mock(ResponseFormatMainRepository.class);
        responseFormats = new ResponseFormatManagementService(rfRepo, resolver, mock(VersionWriteGuard.class),
                mock(ContextScopeService.class), mock(SeedOwnership.class));
        toolRepo = mock(ToolMainRepository.class);
        tools = new ToolManagementService(toolRepo, mock(NodeConfigRepository.class), mock(ApplicationEventPublisher.class),
                resolver, mock(VersionWriteGuard.class), mock(NativeToolCoverage.class), mock(SeedOwnership.class));
    }

    @Test
    void aResponseFormatEditWithASchemaThatIsNotJsonLeavesTheStoredSchema() {
        ResponseFormatMain main = ResponseFormatMain.builder()
                .id(3L).versionId(VERSION).formatName("verdict").schema("{\"type\":\"object\"}").build();
        when(rfRepo.findById(3L)).thenReturn(Optional.of(main));
        ResponseFormatUpdateRequestDto request = new ResponseFormatUpdateRequestDto();
        request.setSchema("{\"type\": \"object\", \"properties\": {");

        assertThatThrownBy(() -> responseFormats.updateResponseFormat(3L, request, VERSION))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT));
        assertThat(main.getSchema()).isEqualTo("{\"type\":\"object\"}");
    }

    @Test
    void aResponseFormatEditWithAMistypedSchemaTypeLeavesTheStoredSchema() {
        ResponseFormatMain main = ResponseFormatMain.builder()
                .id(1L).versionId(VERSION).formatName("verdict").schema("{\"type\":\"object\"}").build();
        when(rfRepo.findById(1L)).thenReturn(Optional.of(main));
        ResponseFormatUpdateRequestDto request = new ResponseFormatUpdateRequestDto();
        request.setSchema("{\"type\":\"objecttest\"}");

        assertThatThrownBy(() -> responseFormats.updateResponseFormat(1L, request, VERSION))
                .isInstanceOf(BusinessException.class).hasMessageContaining("objecttest");
        assertThat(main.getSchema()).isEqualTo("{\"type\":\"object\"}");
    }

    @Test
    void aToolEditWithParametersThatAreNotJsonLeavesTheStoredParameters() {
        ToolMain main = ToolMain.builder()
                .id(2L).versionId(VERSION).toolName("LookupStock").parameters("{\"type\":\"object\"}").build();
        when(toolRepo.findById(2L)).thenReturn(Optional.of(main));
        ToolUpdateRequestDto request = new ToolUpdateRequestDto();
        request.setParameters("not json");

        assertThatThrownBy(() -> tools.updateTool(2L, request, VERSION)).isInstanceOf(BusinessException.class);
        assertThat(main.getParameters()).isEqualTo("{\"type\":\"object\"}");
    }
}
