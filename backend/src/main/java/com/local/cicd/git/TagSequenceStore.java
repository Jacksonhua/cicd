package com.local.cicd.git;

import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class TagSequenceStore {

    private final TagSequenceRepository repository;
    private final TransactionTemplate requiresNew;

    public TagSequenceStore(TagSequenceRepository repository,
                            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * 项目 + pom 版本 + 当天作用域内原子自增，返回分配到的序号。
     *
     * <p>已有行用 PESSIMISTIC_WRITE 锁住后自增；首次插入撞主键时由唯一约束兜底，
     * 在独立事务里插入失败不污染外层事务，随后重读一次，仍不存在则抛出。
     */
    @Transactional
    public int nextSeq(long projectId, String pomVersion, String day) {
        TagSequenceId id = new TagSequenceId(projectId, pomVersion, day);
        Optional<TagSequence> existing = repository.findForUpdate(id);
        if (existing.isPresent()) {
            return bump(existing.get());
        }
        if (insertFirst(id)) {
            return 1;
        }
        // 唯一的重试：别的线程刚刚插入了同一作用域的行，重读后自增；再失败就直接抛
        return repository.findForUpdate(id)
            .map(TagSequenceStore::bump)
            .orElseThrow(() -> new IllegalStateException(
                "tag 序号插入冲突后重试仍失败: project=" + projectId
                    + ", pomVersion=" + pomVersion + ", day=" + day));
    }

    private boolean insertFirst(TagSequenceId id) {
        try {
            requiresNew.executeWithoutResult(status -> {
                TagSequence created = new TagSequence();
                created.setId(id);
                created.setLastSeq(1);
                repository.saveAndFlush(created);
            });
            return true;
        } catch (DataIntegrityViolationException e) {
            return false;
        }
    }

    private static int bump(TagSequence sequence) {
        int next = sequence.getLastSeq() + 1;
        sequence.setLastSeq(next);
        return next;
    }
}
