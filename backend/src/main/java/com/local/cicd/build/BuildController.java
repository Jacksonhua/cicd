package com.local.cicd.build;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.BuildResponse;
import com.local.cicd.build.dto.StageResponse;
import com.local.cicd.common.ApiException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class BuildController {

    private final BuildService buildService;
    private final BuildDispatcher dispatcher;

    public BuildController(BuildService buildService, BuildDispatcher dispatcher) {
        this.buildService = buildService;
        this.dispatcher = dispatcher;
    }

    @PostMapping("/projects/{projectId}/builds")
    public ResponseEntity<BuildResponse> create(@PathVariable long projectId,
                                                @RequestBody(required = false) BuildRequest request) {
        BuildRequest body = request == null ? BuildRequest.empty() : request;
        Build build = buildService.create(projectId, body);
        dispatcher.enqueue(build.getId());
        return ResponseEntity.accepted().body(buildService.response(build.getId()));
    }

    /** 返回 Spring Data Page；列表不带 stages（详情接口才带），按 id 倒序。 */
    @GetMapping("/builds")
    public Page<BuildResponse> list(@RequestParam(required = false) Long projectId,
                                    @RequestParam(required = false) BuildStatus status,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return buildService.pageResponses(projectId, status,
            PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")));
    }

    @GetMapping("/builds/{id}")
    public BuildResponse get(@PathVariable long id) {
        return buildService.response(id);
    }

    /**
     * 按项目内构建号取详情，供前端 URL 使用（{@code /projects/2/builds/1} 就是该项目的 #1）。
     * 全局 id 是数据库实现细节，不该出现在界面的地址里。
     */
    @GetMapping("/projects/{projectId}/builds/{buildNo}")
    public BuildResponse getByNumber(@PathVariable long projectId, @PathVariable long buildNo) {
        return buildService.response(buildService.getByNo(projectId, buildNo).getId());
    }

    @GetMapping("/builds/{id}/stages")
    public List<StageResponse> stages(@PathVariable long id) {
        buildService.get(id);
        return buildService.stageResponses(id);
    }

    @PostMapping("/builds/{id}/cancel")
    public ResponseEntity<BuildResponse> cancel(@PathVariable long id) {
        buildService.cancel(id);
        return ResponseEntity.accepted().body(buildService.response(id));
    }

    @GetMapping("/builds/{id}/log")
    public ResponseEntity<Resource> log(@PathVariable long id) {
        Build build = buildService.get(id);
        if (build.getLogPath() == null) {
            throw ApiException.notFound("BUILD_LOG_NOT_FOUND", "构建尚未产生日志: " + id);
        }
        Path file = Path.of(build.getLogPath());
        if (!Files.isRegularFile(file)) {
            throw ApiException.notFound("BUILD_LOG_NOT_FOUND", "日志文件不存在: " + build.getLogPath());
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8")
            .header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + build.getBuildNo() + ".log\"")
            .body(new FileSystemResource(file));
    }
}
