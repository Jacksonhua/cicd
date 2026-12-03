package com.local.cicd.pipeline.stage;

import com.local.cicd.build.StageType;
import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.docker.DockerfileMaterializer;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageResult;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class ImageStage implements Stage {

    private final DockerService docker;
    private final DockerfileMaterializer materializer;

    public ImageStage(DockerService docker, DockerfileMaterializer materializer) {
        this.docker = docker;
        this.materializer = materializer;
    }

    @Override
    public StageType type() {
        return StageType.IMAGE;
    }

    @Override
    public StageResult run(BuildContext ctx) throws Exception {
        Path workspace = ctx.getWorkspace();
        if (workspace == null) {
            throw new DockerException("IMAGE 阶段缺少工作区：CLONE 未成功", false, -1, "");
        }
        String tag = ctx.getTag();
        if (tag == null || tag.isBlank()) {
            throw new DockerException("IMAGE 阶段缺少 tag：BUILD 未成功分配版本号", false, -1, "");
        }

        ctx.getLog().line("探活 docker daemon");
        docker.version(workspace);

        String dockerfile = materializer.materialize(workspace, ctx.getProject(), ctx.getSettings());
        ctx.getLog().line("使用 Dockerfile: " + dockerfile);

        String imageRef = ctx.getSettings().imageRepo() + ":" + tag;
        ctx.getLog().line("构建镜像: " + imageRef);
        docker.build(workspace, dockerfile, imageRef, ctx.getLog()::line);

        ctx.setImageRef(imageRef);
        return StageResult.ok("镜像 " + imageRef);
    }
}
