package com.daquv.quviagent.sandbox;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface QuringSandboxProfileRepository extends JpaRepository<QuringSandboxProfile, String> {

    Optional<QuringSandboxProfile> findByProfileName(String profileName);
}
