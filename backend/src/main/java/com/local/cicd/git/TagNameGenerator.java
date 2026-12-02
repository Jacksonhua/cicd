package com.local.cicd.git;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class TagNameGenerator {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd", Locale.ROOT);

    private TagNameGenerator() {
    }

    public static String tag(String pomVersion, LocalDate day, int seq) {
        return "v" + requirePomVersion(pomVersion) + "-" + DAY.format(day) + "-"
            + String.format(Locale.ROOT, "%02d", seq);
    }

    static String requirePomVersion(String pomVersion) {
        if (pomVersion == null || pomVersion.isBlank()) {
            throw new IllegalArgumentException("pomVersion 不能为空");
        }
        return pomVersion;
    }
}
