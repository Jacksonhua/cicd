package com.local.cicd.variable.dto;

import com.local.cicd.variable.ProjectVariable;

public record VariableResponse(String key, String value, boolean isSecret,
                               boolean hasValue, String remark) {

    public static VariableResponse of(ProjectVariable v, String plainValue) {
        boolean secret = Boolean.TRUE.equals(v.getIsSecret());
        return new VariableResponse(
            v.getKey(),
            secret ? null : plainValue,
            secret,
            v.getValueEnc() != null && !v.getValueEnc().isBlank(),
            v.getRemark());
    }
}
