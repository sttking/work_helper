package com.daquv.quviagent.apps;


import org.springframework.data.repository.Repository;

interface QuringAppBundleRepository extends Repository<QuringAppBundle, String> {

    QuringAppBundle saveAndFlush(QuringAppBundle bundle);

    boolean existsById(String bundleHash);
}
