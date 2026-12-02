package com.local.cicd.common;

public final class Masker {

    public static final String MASK = "********";

    private Masker() {
    }

    public static String mask(String value) {
        return value == null ? null : MASK;
    }
}
