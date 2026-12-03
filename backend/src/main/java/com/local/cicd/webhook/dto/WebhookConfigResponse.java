package com.local.cicd.webhook.dto;

/**
 * @param url      展示给用户的完整地址；serverBaseUrl 未配置时退回相对路径
 * @param path     相对路径，始终可用
 * @param token    同时也是 GitHub 侧 "Secret" 要填的值
 * @param branch   当前接受的默认分支（约定场景显示 main）
 * @param absolute url 是否为绝对地址
 */
public record WebhookConfigResponse(String url, String path, String token, String branch,
                                    boolean absolute) {
}
