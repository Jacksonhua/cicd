package com.local.cicd.pipeline.stage;

import com.local.cicd.build.StageType;
import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryService;
import org.springframework.stereotype.Component;

@Component
public class PushStage implements Stage {

    private final DockerService docker;
    private final RegistryService registries;
    private final RegistryRepository registryRepository;

    public PushStage(DockerService docker, RegistryService registries,
                     RegistryRepository registryRepository) {
        this.docker = docker;
        this.registries = registries;
        this.registryRepository = registryRepository;
    }

    @Override
    public StageType type() {
        return StageType.PUSH;
    }

    @Override
    public StageResult run(BuildContext ctx) throws Exception {
        Long registryId = ctx.getProject().getRegistryId();
        if (registryId == null) {
            ctx.getLog().line("未配置 registry，跳过镜像推送");
            return StageResult.skipped("未配置镜像仓库");
        }

        String imageRef = ctx.getImageRef();
        if (imageRef == null || imageRef.isBlank()) {
            throw new DockerException("PUSH 阶段缺少 imageRef：IMAGE 阶段未成功", false, -1, "");
        }

        Registry registry = registryRepository.findById(registryId)
            .orElseThrow(() -> new DockerException(
                "镜像仓库配置不存在: id=" + registryId + "（请检查项目设置里的 registry）",
                false, -1, ""));
        String password = registries.loadPassword(registryId);

        ctx.getLog().line("登录镜像仓库: " + registry.getHost());
        docker.login(registry.getHost(), registry.getUsername(), password, ctx.getLog()::line);

        ctx.getLog().line("推送镜像: " + imageRef);
        docker.push(imageRef, ctx.getLog()::line);

        return StageResult.ok("已推送 " + imageRef);
    }
}
