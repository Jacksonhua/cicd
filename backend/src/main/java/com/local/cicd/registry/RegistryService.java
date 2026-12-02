package com.local.cicd.registry;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.Masker;
import com.local.cicd.common.RegistryHost;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.registry.dto.RegistryRequest;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistryService {

    private final RegistryRepository repository;
    private final SecretCipher cipher;

    public RegistryService(RegistryRepository repository, SecretCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<Registry> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public RegistryView findView(long id) {
        Registry r = get(id);
        return new RegistryView(r.getHost(), r.getNamespace());
    }

    @Transactional(readOnly = true)
    public String loadPassword(long id) {
        return cipher.decrypt(get(id).getPasswordEnc());
    }

    @Transactional
    public Registry create(RegistryRequest request) {
        requireNameAvailable(request.name(), null);
        Registry r = new Registry();
        r.setCreatedAt(LocalDateTime.now());
        apply(r, request);
        return repository.save(r);
    }

    @Transactional
    public Registry update(long id, RegistryRequest request) {
        Registry r = get(id);
        requireNameAvailable(request.name(), id);
        apply(r, request);
        return repository.save(r);
    }

    @Transactional
    public void delete(long id) {
        Registry r = get(id);
        if (repository.countProjectsUsing(id) > 0) {
            throw ApiException.conflict("REGISTRY_IN_USE",
                "镜像仓库仍被项目引用，无法删除: " + id);
        }
        repository.delete(r);
    }

    private void requireNameAvailable(String name, Long excludeId) {
        boolean taken = excludeId == null
            ? repository.existsByName(name)
            : repository.existsByNameAndIdNot(name, excludeId);
        if (taken) {
            throw ApiException.conflict("REGISTRY_NAME_TAKEN", "镜像仓库名称已存在: " + name);
        }
    }

    private Registry get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("REGISTRY_NOT_FOUND",
                "镜像仓库不存在: " + id));
    }

    private void apply(Registry r, RegistryRequest request) {
        if (Masker.MASK.equals(request.password())) {
            throw ApiException.badRequest("SECRET_PLACEHOLDER_REJECTED",
                "不能保存脱敏占位符，请重新输入密钥");
        }
        String host = RegistryHost.normalize(request.host());
        if (host.isEmpty()) {
            throw ApiException.badRequest("INVALID_REGISTRY_HOST", "镜像仓库地址不能为空");
        }
        r.setName(request.name());
        r.setHost(host);
        r.setNamespace(request.namespace());
        r.setUsername(request.username());
        r.setPasswordEnc(cipher.encrypt(request.password()));
    }
}
