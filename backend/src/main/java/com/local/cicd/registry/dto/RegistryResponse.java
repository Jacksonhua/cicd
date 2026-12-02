package com.local.cicd.registry.dto;

import com.local.cicd.registry.Registry;

public record RegistryResponse(Long id, String name, String host, String namespace,
                               String username, boolean hasPassword) {

    public static RegistryResponse from(Registry r) {
        return new RegistryResponse(r.getId(), r.getName(), r.getHost(), r.getNamespace(),
            r.getUsername(), r.getPasswordEnc() != null && !r.getPasswordEnc().isBlank());
    }
}
