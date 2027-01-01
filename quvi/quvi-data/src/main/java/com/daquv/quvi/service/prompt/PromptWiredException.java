package com.daquv.quvi.service.prompt;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.stream.Collectors;

/** 같은 version 의 배선이 가리키는 prompt 는 지우지 않는다 — 문구는 각 출구가 제 독자에 맞춰 {@link #nodes()} 로 다시 쓴다. */
public class PromptWiredException extends BusinessException {

    private final List<NodeType> nodes;

    public PromptWiredException(List<NodeType> nodes) {
        super(HttpStatus.CONFLICT, "This prompt is wired to "
                + nodes.stream().map(Enum::name).collect(Collectors.joining(", "))
                + ". Wire another prompt to those nodes first.");
        this.nodes = List.copyOf(nodes);
    }

    public List<NodeType> nodes() {
        return nodes;
    }
}
