package com.daquv.quviagent.settings;

import java.util.Optional;

import org.springframework.data.repository.Repository;

interface QuringUserScreenChoiceRepository extends Repository<QuringUserScreenChoice, String> {

    Optional<QuringUserScreenChoice> findById(String userId);

    QuringUserScreenChoice save(QuringUserScreenChoice choice);
}
