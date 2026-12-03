package com.local.cicd.support;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.ToolProperties;
import java.nio.file.Path;

public final class TestProperties {

    public static final String SECRET_KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    private TestProperties() {
    }

    public static CicdProperties at(Path home) {
        return at(home.toString());
    }

    public static CicdProperties at(String home) {
        return new CicdProperties(home, SECRET_KEY, "Asia/Shanghai", 2, 30, 5, null,
            new ToolProperties(null, null, null));
    }
}
