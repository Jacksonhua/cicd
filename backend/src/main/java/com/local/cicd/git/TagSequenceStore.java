package com.local.cicd.git;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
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
     * <p>读 + 自增/插入整体在一个独立事务里完成：提交即释放行锁，不存在“外层持锁等内层插入”
     * 的环。首次插入撞主键（另一个事务抢先插入）时，在事务外重试一次；再失败则抛出并保留原始 cause。
     */
    public int nextSeq(long projectId, String pomVersion, String day) {
        TagNameGenerator.requirePomVersion(pomVersion);
        DuplicateKeyException lastConflict = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Integer seq = requiresNew.execute(status -> bump(projectId, pomVersion, day));
                if (seq != null) {
                    return seq;
                }
            } catch (DuplicateKeyException e) {
                // 另一个事务先插入了同一主键，重试一次即可读到它
                lastConflict = e;
            }
        }
        throw new IllegalStateException(
            "tag 序号分配失败（重试后仍冲突）: " + projectId + "/" + pomVersion + "/" + day,
            lastConflict);
    }

    private Integer bump(long projectId, String pomVersion, String day) {
        TagSequenceId id = new TagSequenceId(projectId, pomVersion, day);
        return repository.findForUpdate(id)
            .map(existing -> {
                int next = existing.getLastSeq() + 1;
                existing.setLastSeq(next);
                return next;
            })
            .orElseGet(() -> {
                TagSequence created = new TagSequence();
                created.setId(id);
                created.setLastSeq(1);
                repository.saveAndFlush(created);
                return 1;
            });
    }
}
