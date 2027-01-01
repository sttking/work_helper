package com.daquv.quviagent.sandbox;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface QuringSandboxProfileChoiceRepository extends JpaRepository<QuringSandboxProfileChoice, String> {

    List<QuringSandboxProfileChoice> findByProfileId(String profileId);

    long countByProfileId(String profileId);

    void deleteByProfileId(String profileId);
}
