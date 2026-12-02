package com.local.cicd.common;

import java.util.Locale;

public final class RegistryHost {

    private RegistryHost() {
    }

    /** registry 允许填 https://host/ 这种形式，入库前统一小写并剥掉 scheme 和尾斜杠。 */
    public static String normalize(String host) {
        if (host == null) {
            return "";
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
