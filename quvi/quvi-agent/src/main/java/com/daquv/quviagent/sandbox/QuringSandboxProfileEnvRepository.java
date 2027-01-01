package com.daquv.quviagent.sandbox;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

interface QuringSandboxProfileEnvRepository extends JpaRepository<QuringSandboxProfileEnv, String> {

    List<QuringSandboxProfileEnv> findByProfileId(String profileId);

    void deleteByProfileId(String profileId);
}
