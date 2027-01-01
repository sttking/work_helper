package com.daquv.quviagent.settings;

import java.util.Collection;
import java.util.List;

import org.springframework.data.repository.Repository;

interface DeploymentSettingRepository extends Repository<DeploymentSetting, String> {

    DeploymentSetting save(DeploymentSetting setting);

    List<DeploymentSetting> findBySettingKeyIn(Collection<String> keys);

    void deleteById(String key);
}
