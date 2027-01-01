package com.daquv.quviagent.atrest;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

interface DeploymentSecretRepository extends Repository<DeploymentSecret, String> {

    Optional<DeploymentSecret> findById(String name);

    List<DeploymentSecret> findAll();

    DeploymentSecret save(DeploymentSecret secret);

    DeploymentSecret saveAndFlush(DeploymentSecret secret);

    void deleteById(String name);

    void flush();
}
