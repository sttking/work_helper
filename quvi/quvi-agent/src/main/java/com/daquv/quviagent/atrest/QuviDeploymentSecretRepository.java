package com.daquv.quviagent.atrest;

import java.util.Optional;

import org.springframework.data.repository.Repository;

interface QuviDeploymentSecretRepository extends Repository<QuviDeploymentSecret, String> {

    Optional<QuviDeploymentSecret> findById(String name);
}
