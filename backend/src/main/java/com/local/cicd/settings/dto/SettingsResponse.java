package com.local.cicd.settings.dto;

import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsValues;

public record SettingsResponse(String home, SettingsValues stored, SettingsValues defaults,
                               EffectiveSettings effective) {
}
