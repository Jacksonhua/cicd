package com.local.cicd.registry;

import com.local.cicd.common.ApiException;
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
        Credential c = new Credential();
        c.setCreatedAt(LocalDateTime.now());
        apply(c, request);
        return repository.save(c);
    }

    @Transactional
    public Credential update(long id, CredentialRequest request) {
        Credential c = get(id);
        apply(c, request);
        return repository.save(c);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(get(id));
    }

    private Credential get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("CREDENTIAL_NOT_FOUND",
                "Git 凭证不存在: " + id));
    }

    private void apply(Credential c, CredentialRequest request) {
        c.setName(request.name());
        c.setType(request.type());
        c.setUsername(request.username());
        c.setSecretEnc(cipher.encrypt(request.secret()));
    }
}
