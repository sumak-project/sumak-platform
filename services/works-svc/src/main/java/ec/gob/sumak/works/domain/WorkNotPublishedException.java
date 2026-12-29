package ec.gob.sumak.works.domain;

/** A payment voucher can only be registered against a published work. */
public final class WorkNotPublishedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public WorkNotPublishedException() {
    super("work is not published");
  }
}
