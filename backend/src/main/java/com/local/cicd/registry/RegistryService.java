package com.local.cicd.registry;

import com.local.cicd.common.ApiException;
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
        Registry r = new Registry();
        r.setCreatedAt(LocalDateTime.now());
        apply(r, request);
        return repository.save(r);
    }

    @Transactional
    public Registry update(long id, RegistryRequest request) {
        Registry r = get(id);
        apply(r, request);
        return repository.save(r);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(get(id));
    }

    private Registry get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("REGISTRY_NOT_FOUND",
                "镜像仓库不存在: " + id));
    }

    private void apply(Registry r, RegistryRequest request) {
        r.setName(request.name());
        r.setHost(RegistryHost.normalize(request.host()));
        r.setNamespace(request.namespace());
        r.setUsername(request.username());
        r.setPasswordEnc(cipher.encrypt(request.password()));
    }
}
