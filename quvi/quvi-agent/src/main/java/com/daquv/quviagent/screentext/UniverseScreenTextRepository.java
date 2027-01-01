package com.daquv.quviagent.screentext;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

interface UniverseScreenTextRepository extends Repository<UniverseScreenText, UniverseScreenText.Key> {

    List<UniverseScreenText> findByUniverseId(Long universeId);

    Optional<UniverseScreenText> findById(UniverseScreenText.Key key);

    UniverseScreenText save(UniverseScreenText row);

    void delete(UniverseScreenText row);
}
