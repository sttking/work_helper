package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.repository.PipelineObjectRepository;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 한 대상 DB Source 위에서 QUVI 가 만든 것의 목록 — 이름은 소문자로 맞춰 견준다. 넣고 빼는 것은 각각 바로 저장된다. Stream 의 적재가
 * 쓰면 새로 넣는 테이블에 그 Stream 의 테이블 이름을 단다.
 */
final class PipelineObjectRegistry implements PipelineLoader.Registry {

    private final PipelineObjectRepository repo;
    private final Long dbSourceId;
    private final Long pipelineId;
    private final String pipelineName;
    private final String streamTable;
    // 목록에 새로 오른 것("schema" 나 "schema.table") — 대상에 만든 일의 Audit Log 줄을 남긴다.
    private final Consumer<String> onListed;
    // 목록에 다시 오른 이어받은 테이블 — 이어받은 일의 Audit Log 줄을 남긴다.
    private final Consumer<String> onAdopted;
    // 실행이 대상에서 지운 옛 세대 — 지운 일의 Audit Log 줄을 남긴다.
    private final Consumer<String> onDropped;

    PipelineObjectRegistry(PipelineObjectRepository repo, Long dbSourceId, Long pipelineId, String pipelineName,
                           String streamTable) {
        this(repo, dbSourceId, pipelineId, pipelineName, streamTable, x -> { });
    }

    PipelineObjectRegistry(PipelineObjectRepository repo, Long dbSourceId, Long pipelineId, String pipelineName,
                           String streamTable, Consumer<String> onListed) {
        this(repo, dbSourceId, pipelineId, pipelineName, streamTable, onListed, onListed, x -> { });
    }

    PipelineObjectRegistry(PipelineObjectRepository repo, Long dbSourceId, Long pipelineId, String pipelineName,
                           String streamTable, Consumer<String> onListed, Consumer<String> onAdopted,
                           Consumer<String> onDropped) {
        this.repo = repo;
        this.dbSourceId = dbSourceId;
        this.pipelineId = pipelineId;
        this.pipelineName = pipelineName;
        this.streamTable = streamTable;
        this.onListed = onListed;
        this.onAdopted = onAdopted;
        this.onDropped = onDropped;
    }

    @Override
    public boolean isListed(String schema, String table) {
        return find(PipelineObjectKind.TABLE, schema, table) != null;
    }

    @Override
    public void listTable(String schema, String table) {
        list(PipelineObjectKind.TABLE, schema, table, null, onListed);
    }

    @Override
    public void listAdopted(String schema, String table) {
        list(PipelineObjectKind.TABLE, schema, table, null, onAdopted);
    }

    // 이어받는 저장은 이미 목록에 있는 테이블도 이 Pipeline 과 Stream 의 것으로 단다 — 지운 Pipeline 이나, 놓아주지 않고 Stream 을 뺀
    // Pipeline 의 것으로 남겨 두면 싣는 Pipeline 의 Pipeline Object 에 그 테이블이 없다. 다른 Pipeline 이 싣는 테이블은 저장이 앞서
    // 거절했다.
    void adoptTable(String schema, String table) {
        PipelineObject o = find(PipelineObjectKind.TABLE, schema, table);
        if (o == null) {
            listTable(schema, table);
            return;
        }
        if (Objects.equals(o.getPipelineId(), pipelineId) && Objects.equals(o.getStreamTable(), norm(streamTable))) return;
        o.setPipelineId(pipelineId);
        o.setPipelineName(pipelineName);
        o.setStreamTable(norm(streamTable));
        repo.save(o);
        onListed.accept(schema == null ? table : schema + "." + table);
    }

    @Override
    public void unlistTable(String schema, String table) {
        PipelineObject o = find(PipelineObjectKind.TABLE, schema, table);
        if (o != null) repo.delete(o);
    }

    @Override
    public void generationDropped(String schema, String table) {
        onDropped.accept(schema == null ? table : schema + "." + table);
    }

    @Override
    public void listSchema(String schema) {
        list(PipelineObjectKind.SCHEMA, schema, null, null, onListed);
    }

    @Override
    public void unlistSchema(String schema) {
        PipelineObject o = find(PipelineObjectKind.SCHEMA, schema, null);
        if (o != null) repo.delete(o);
    }

    @Override
    public LocalDateTime setAsideAt(String schema, String table) {
        PipelineObject o = find(PipelineObjectKind.TABLE, schema, table);
        return o == null ? null : o.getSetAsideAt();
    }

    @Override
    public void markSetAside(String schema, String table, LocalDateTime at) {
        PipelineObject o = find(PipelineObjectKind.TABLE, schema, table);
        if (o == null) {
            list(PipelineObjectKind.TABLE, schema, table, at, onListed);
            return;
        }
        o.setSetAsideAt(at);
        repo.save(o);
    }

    private void list(PipelineObjectKind kind, String schema, String name, LocalDateTime setAsideAt,
                      Consumer<String> then) {
        if (find(kind, schema, name) != null) return;
        repo.save(PipelineObject.builder().pipelineId(pipelineId).pipelineName(pipelineName).dbSourceId(dbSourceId)
                .kind(kind).schemaName(norm(schema)).objectName(norm(name)).createdAt(LocalDateTime.now())
                .streamTable(kind == PipelineObjectKind.TABLE ? norm(streamTable) : null).setAsideAt(setAsideAt)
                .build());
        then.accept(name == null ? schema : schema == null ? name : schema + "." + name);
    }

    // 적재가 짓는 이름(새 테이블·곁·세대)은 그 이름을 지은 Stream 의 것으로만 본다 — DB Source 전체에서 찾으면 그런 꼴의 이름을 가진
    // 다른 Stream 의 실제 테이블을 이 Stream 의 남은 것·비켜 둔 것으로 알고 지우거나 가져온다.
    private PipelineObject find(PipelineObjectKind kind, String schema, String name) {
        boolean scoped = kind == PipelineObjectKind.TABLE && streamTable != null && PipelineLoader.loadName(name);
        for (PipelineObject o : repo.findByDbSourceIdAndKind(dbSourceId, kind)) {
            if (Objects.equals(o.getSchemaName(), norm(schema)) && Objects.equals(o.getObjectName(), norm(name))
                    && (!scoped || Objects.equals(o.getStreamTable(), norm(streamTable)))) {
                return o;
            }
        }
        return null;
    }

    static String norm(String s) {
        return s == null || s.isBlank() ? null : s.toLowerCase(Locale.ROOT);
    }
}
