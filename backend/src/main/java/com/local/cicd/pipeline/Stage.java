package com.local.cicd.pipeline;

import com.local.cicd.build.StageType;

public interface Stage {

    StageType type();

    StageResult run(BuildContext ctx) throws Exception;
}
