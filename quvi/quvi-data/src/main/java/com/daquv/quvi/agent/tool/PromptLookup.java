package com.daquv.quvi.agent.tool;

import java.util.List;
import java.util.stream.Collectors;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;

/**
 * 이름(+description)으로 그 version 의 prompt 행 하나를 찾는다 — {@code GetContext}·{@code EditContext}·
 * {@code DeleteContext} 가 공유한다. 읽는 쪽과 고치는 쪽이 같은 이름을 같은 행으로 읽어야 한다. 같은 이름이 여럿인데 description 이 없으면 고르지 않고 거부한다.
 */
final class PromptLookup {

    private PromptLookup() {}

    /** @param error null 이면 찾은 것이고, non-null 이면 그대로 돌려줄 tool 응답이다 */
    record Result(PromptMain main, String error) {}

    static Result find(PromptMainRepository repository, Long versionId, String name, String description) {
        List<PromptMain> mains = repository.findByVersionIdAndPromptNameAndStatus(
                versionId, name, PromptStatus.ACTIVE);
        if (mains.isEmpty()) {
            return new Result(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Prompt not found: " + name));
        }
        if (mains.size() == 1) {
            return new Result(mains.get(0), null);
        }
        if (description == null || description.isBlank()) {
            String available = mains.stream()
                    .map(PromptMain::getDescription)
                    .collect(Collectors.joining(", "));
            return new Result(null, ToolResponse.error(ToolResponse.AMBIGUOUS_MATCH,
                    "Multiple prompts found for name '" + name
                            + "'. Specify 'description' to disambiguate. Available: [" + available + "]"));
        }
        String desc = description.trim();
        return mains.stream()
                .filter(p -> desc.equals(p.getDescription()))
                .findFirst()
                .map(p -> new Result(p, null))
                .orElseGet(() -> new Result(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "Prompt not found: name='" + name + "', description='" + desc + "'")));
    }
}
