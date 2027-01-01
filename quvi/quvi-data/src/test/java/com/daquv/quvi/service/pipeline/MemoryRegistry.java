package com.daquv.quvi.service.pipeline;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 시험 받침 — 메모리 위의 Pipeline Object 목록. 이름은 "schema.table", 스키마는 "schema" 로 든다. */
final class MemoryRegistry implements PipelineLoader.Registry {

    final Set<String> listed = new HashSet<>();
    final Map<String, LocalDateTime> setAside = new HashMap<>();

    @Override
    public boolean isListed(String schema, String table) {
        return listed.contains(schema + "." + table);
    }

    @Override
    public void listTable(String schema, String table) {
        listed.add(schema + "." + table);
    }

    @Override
    public void listAdopted(String schema, String table) {
        listTable(schema, table);
    }

    @Override
    public void unlistTable(String schema, String table) {
        listed.remove(schema + "." + table);
        setAside.remove(schema + "." + table);
    }

    @Override
    public void generationDropped(String schema, String table) {
    }

    @Override
    public void listSchema(String schema) {
        listed.add(schema);
    }

    @Override
    public void unlistSchema(String schema) {
        listed.remove(schema);
    }

    @Override
    public LocalDateTime setAsideAt(String schema, String table) {
        return isListed(schema, table) ? setAside.get(schema + "." + table) : null;
    }

    @Override
    public void markSetAside(String schema, String table, LocalDateTime at) {
        listTable(schema, table);
        setAside.put(schema + "." + table, at);
    }
}
