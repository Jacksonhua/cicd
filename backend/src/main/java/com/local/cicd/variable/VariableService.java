package com.local.cicd.variable;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.Masker;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.project.ProjectService;
import com.local.cicd.variable.dto.VariableRequest;
import com.local.cicd.variable.dto.VariableResponse;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VariableService {

    private static final Pattern KEY_PATTERN =
        Pattern.compile("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_]*)*$");

    private final ProjectVariableRepository repository;
    private final ProjectService projectService;
    private final SecretCipher cipher;

    public VariableService(ProjectVariableRepository repository,
                           ProjectService projectService,
                           SecretCipher cipher) {
        this.repository = repository;
        this.projectService = projectService;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<VariableResponse> list(long projectId) {
        projectService.get(projectId);
        return repository.findByProjectIdOrderByKeyAsc(projectId).stream()
            // 敏感值不需要解密：hasValue 只看有没有密文
            .map(v -> VariableResponse.of(v,
                Boolean.TRUE.equals(v.getIsSecret()) ? null : cipher.decrypt(v.getValueEnc())))
            .toList();
    }

    @Transactional
    public VariableResponse upsert(long projectId, VariableRequest request) {
        projectService.get(projectId);
        if (!KEY_PATTERN.matcher(request.key()).matches()) {
            throw ApiException.badRequest("INVALID_VARIABLE_KEY",
                "变量 key 只能是小写点号命名，例如 spring.datasource.password");
        }
        // 占位符无条件拒绝：非敏感变量传回 ******** 会覆盖真实值，必须挡在任何分支之前
        if (Masker.MASK.equals(request.value())) {
            throw ApiException.badRequest("SECRET_PLACEHOLDER_REJECTED",
                "变量值不能是脱敏占位符，请重新输入");
        }
        if (Boolean.TRUE.equals(request.isSecret())
                && (request.value() == null || request.value().isBlank())) {
            throw ApiException.badRequest("SECRET_PLACEHOLDER_REJECTED",
                "敏感值不能为空");
        }
        ProjectVariable variable = repository.findByProjectIdAndKey(projectId, request.key())
            .orElseGet(() -> {
                ProjectVariable v = new ProjectVariable();
                v.setProjectId(projectId);
                v.setKey(request.key());
                return v;
            });
        variable.setValueEnc(cipher.encrypt(request.value()));
        variable.setIsSecret(request.isSecret());
        variable.setRemark(request.remark());
        ProjectVariable saved = repository.save(variable);
        return VariableResponse.of(saved, request.value());
    }

    @Transactional
    public void delete(long projectId, String key) {
        projectService.get(projectId);
        repository.findByProjectIdAndKey(projectId, key).ifPresent(repository::delete);
    }

    @Transactional(readOnly = true)
    public List<RenderedVariable> loadForRender(long projectId) {
        return repository.findByProjectIdOrderByKeyAsc(projectId).stream()
            .map(v -> new RenderedVariable(
                v.getKey(),
                cipher.decrypt(v.getValueEnc()),
                Boolean.TRUE.equals(v.getIsSecret())))
            .toList();
    }
}
