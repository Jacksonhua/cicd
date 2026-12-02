package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class TagSequenceStoreTest {

    private static final long PROJECT_ID = 7L;
    private static final String VERSION = "1.0.0";
    private static final String DAY = "261201";

    private final TagSequenceRepository repository = mock(TagSequenceRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TagSequenceStore store = new TagSequenceStore(repository, transactionManager);

    private final TagSequenceId id = new TagSequenceId(PROJECT_ID, VERSION, DAY);

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void retriesOnceAndReadsRowInsertedByCompetingTransaction() {
        TagSequence existing = new TagSequence();
        existing.setId(id);
        existing.setLastSeq(5);

        when(repository.findForUpdate(id))
            .thenReturn(Optional.empty())
            .thenReturn(Optional.of(existing));
        when(repository.saveAndFlush(any(TagSequence.class)))
            .thenThrow(new DuplicateKeyException("duplicate primary key"));

        assertThat(store.nextSeq(PROJECT_ID, VERSION, DAY)).isEqualTo(6);
        verify(repository, times(2)).findForUpdate(id);
        verify(repository).saveAndFlush(any(TagSequence.class));
    }

    @Test
    void failsWithCauseWhenConflictPersistsAfterOneRetry() {
        when(repository.findForUpdate(id)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(TagSequence.class)))
            .thenThrow(new DuplicateKeyException("duplicate primary key"));

        assertThatThrownBy(() -> store.nextSeq(PROJECT_ID, VERSION, DAY))
            .isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(DuplicateKeyException.class);
        verify(repository, times(2)).findForUpdate(id);
        verify(repository, times(2)).saveAndFlush(any(TagSequence.class));
    }

    @Test
    void doesNotSwallowNonDuplicateIntegrityFailures() {
        DataIntegrityViolationException foreignKey = new DataIntegrityViolationException(
            "foreign key violation", new SQLException("fk"));
        when(repository.findForUpdate(id)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(TagSequence.class))).thenThrow(foreignKey);

        assertThatThrownBy(() -> store.nextSeq(PROJECT_ID, VERSION, DAY))
            .isSameAs(foreignKey);
        verify(repository, times(1)).findForUpdate(id);
    }

    @Test
    void rejectsBlankPomVersionBeforeTouchingDatabase() {
        assertThatThrownBy(() -> store.nextSeq(PROJECT_ID, "  ", DAY))
            .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }
}
