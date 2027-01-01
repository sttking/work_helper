package com.daquv.quviagent.group;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface QuringIdpAttributeMappingRepository extends Repository<QuringIdpAttributeMapping, Long> {

    @Query("select m from QuringIdpAttributeMapping m order by m.source, m.idpName")
    List<QuringIdpAttributeMapping> findAllLines();

    QuringIdpAttributeMapping save(QuringIdpAttributeMapping mapping);

    @Modifying
    @Query("delete from QuringIdpAttributeMapping m")
    int deleteAllLines();
}
