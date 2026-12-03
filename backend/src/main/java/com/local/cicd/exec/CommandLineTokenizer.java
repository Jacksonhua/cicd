package com.local.cicd.exec;

import java.util.ArrayList;
import java.util.List;

public final class CommandLineTokenizer {

    private CommandLineTokenizer() {
    }

    /** 把默认构建命令切成 argv；支持成对单/双引号，不处理转义（Maven 参数不需要）。 */
    public static List<String> split(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;

        for (int index = 0; index < commandLine.length(); index++) {
            char ch = commandLine.charAt(index);
            if (ch == '\'' && !inDouble) {
                inSingle = !inSingle;
                continue;
            }
            if (ch == '"' && !inSingle) {
                inDouble = !inDouble;
                continue;
            }
            if (Character.isWhitespace(ch) && !inSingle && !inDouble) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(ch);
        }

        if (inSingle || inDouble) {
            throw new IllegalArgumentException("命令缺少闭合引号: " + commandLine);
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}
