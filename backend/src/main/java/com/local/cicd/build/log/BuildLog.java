package com.local.cicd.build.log;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.nio.file.Path;

public interface BuildLog {

    void line(String text);

    void stage(StageType type, StageStatus status, String message);

    Path path();
}
