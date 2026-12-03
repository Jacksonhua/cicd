package com.local.cicd.deploy;

import java.util.Optional;

/**
 * 重部署只需要 build 的四个字段，用窄接口而不是整个 Build 实体，
 * 避免 M5 反向依赖 M3 的实体细节。
 */
public interface BuildImageLookup {

    Optional<BuildImage> find(long buildId);

    record BuildImage(long buildId, long projectId, long buildNo, String imageRef) {
    }
}
