package com.daquv.quviagent.words;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.DeploymentLanguage;
import com.daquv.quviagent.settings.UserSettingService;

/** The screen language of a person: the one they set, or the deployment's. */
@Component
public class PersonLanguage {

    private final UserSettingService settings;
    private final DeploymentLanguage deployment;

    public PersonLanguage(UserSettingService settings, DeploymentLanguage deployment) {
        this.settings = settings;
        this.deployment = deployment;
    }

    /** @param person null where nobody is known */
    public String of(String person) {
        String chosen = person == null ? null : settings.chosen(new PersonKey(person)).get(UserSettingService.LANGUAGE);
        return chosen == null || chosen.isBlank() ? deployment.get() : chosen;
    }

    public Words.Scope speakTo(String person) {
        return Words.speak(() -> of(person));
    }
}
