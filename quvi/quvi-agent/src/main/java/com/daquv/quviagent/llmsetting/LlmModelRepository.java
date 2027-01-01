package com.daquv.quviagent.llmsetting;

import java.util.List;
import java.util.Optional;
import org.springframework.data.repository.Repository;

interface LlmModelRepository extends Repository<LlmModel, String> {

    LlmModel save(LlmModel model);

    Optional<LlmModel> findById(String id);

    List<LlmModel> findAllByOrderByCreatedAtAscModelIdAsc();

    List<LlmModel> findByProviderId(String providerId);

    void deleteById(String id);
}
