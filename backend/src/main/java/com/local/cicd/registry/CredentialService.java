package com.local.cicd.registry;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.Masker;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.registry.dto.CredentialRequest;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CredentialService {

    private final CredentialRepository repository;
    private final SecretCipher cipher;

    public CredentialService(CredentialRepository repository, SecretCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<Credential> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public String loadSecret(long id) {
        return cipher.decrypt(get(id).getSecretEnc());
    }

    @Transactional
    public Credential create(CredentialRequest request) {
        requireNameAvailable(request.name(), null);
        Credential c = new Credential();
        c.setCreatedAt(LocalDateTime.now());
        apply(c, request);
        return repository.save(c);
    }

    @Transactional
    public Credential update(long id, CredentialRequest request) {
        Credential c = get(id);
        requireNameAvailable(request.name(), id);
        apply(c, request);
        return repository.save(c);
    }

    @Transactional
    public void delete(long id) {
        Credential c = get(id);
        if (repository.countProjectsUsing(id) > 0) {
            throw ApiException.conflict("CREDENTIAL_IN_USE",
                "Git 凭证仍被项目引用，无法删除: " + id);
        }
        repository.delete(c);
    }

    private void requireNameAvailable(String name, Long excludeId) {
        boolean taken = excludeId == null
            ? repository.existsByName(name)
            : repository.existsByNameAndIdNot(name, excludeId);
        if (taken) {
            throw ApiException.conflict("CREDENTIAL_NAME_TAKEN", "Git 凭证名称已存在: " + name);
        }
    }

    private Credential get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("CREDENTIAL_NOT_FOUND",
                "Git 凭证不存在: " + id));
    }

    private void apply(Credential c, CredentialRequest request) {
        if (Masker.MASK.equals(request.secret())) {
            throw ApiException.badRequest("SECRET_PLACEHOLDER_REJECTED",
                "不能保存脱敏占位符，请重新输入密钥");
        }
        c.setName(request.name());
        c.setType(request.type());
        c.setUsername(request.username());
        c.setSecretEnc(cipher.encrypt(request.secret()));
    }
}
