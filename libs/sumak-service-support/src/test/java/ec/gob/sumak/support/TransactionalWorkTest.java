package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class TransactionalWorkTest {
  private static final class StoreFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    StoreFailure(Throwable cause) {
      super(cause);
    }
  }

  private static final class Manager implements PlatformTransactionManager {
    private final boolean failToOpen;
    private int commits;

    Manager(boolean failToOpen) {
      this.failToOpen = failToOpen;
    }

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
      if (failToOpen) {
        throw new CannotCreateTransactionException("synthetic");
      }
      return new SimpleTransactionStatus();
    }

    @Override
    public void commit(TransactionStatus status) {
      commits++;
    }

    @Override
    public void rollback(TransactionStatus status) {
      // Not needed by these tests.
    }
  }

  @Test
  void returnsTheResultAndCommits() {
    var manager = new Manager(false);
    var work = new TransactionalWork(new TransactionTemplate(manager), StoreFailure::new);

    assertThat(work.execute(() -> "done")).isEqualTo("done");
    assertThat(manager.commits).isEqualTo(1);
  }

  @Test
  void mapsTransactionFailureToTheStoreException() {
    var work = new TransactionalWork(new TransactionTemplate(new Manager(true)), StoreFailure::new);

    assertThatThrownBy(() -> work.execute(() -> "never"))
        .isInstanceOf(StoreFailure.class)
        .hasCauseInstanceOf(CannotCreateTransactionException.class);
  }

  @Test
  void mapsDataAccessFailureToTheStoreException() {
    var work =
        new TransactionalWork(new TransactionTemplate(new Manager(false)), StoreFailure::new);

    assertThatThrownBy(
            () ->
                work.execute(
                    () -> {
                      throw new DataAccessResourceFailureException("synthetic");
                    }))
        .isInstanceOf(StoreFailure.class)
        .hasCauseInstanceOf(DataAccessResourceFailureException.class);
  }
}
