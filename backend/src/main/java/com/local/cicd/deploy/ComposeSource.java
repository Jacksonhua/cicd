package com.local.cicd.deploy;

/**
 * @param origin       来源描述：仓库内相对路径，或 "project.composeContent"
 * @param content      已做 {{key}} 替换（REPO 模式是文件原文）
 * @param fromOverride 是否来自项目覆盖内容
 */
public record ComposeSource(String origin, String content, boolean fromOverride) {
}
