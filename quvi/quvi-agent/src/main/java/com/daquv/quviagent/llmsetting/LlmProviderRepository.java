package com.daquv.quviagent.llmsetting;

import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

interface LlmProviderRepository extends Repository<LlmProvider, String> {

    LlmProvider save(LlmProvider provider);

    Optional<LlmProvider> findById(String id);

    List<LlmProvider> findAllByOrderByCreatedAtAscProviderIdAsc();

    long count();

    void deleteById(String id);
}
