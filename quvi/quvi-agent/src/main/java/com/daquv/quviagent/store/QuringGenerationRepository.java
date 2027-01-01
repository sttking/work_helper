package com.daquv.quviagent.store;

import org.springframework.data.repository.Repository;

interface QuringGenerationRepository extends Repository<QuringGeneration, String> {

    QuringGeneration save(QuringGeneration generation);
}
