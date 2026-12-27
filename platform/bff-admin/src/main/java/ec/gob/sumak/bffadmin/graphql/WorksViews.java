package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.works.v1.PublishWorkResponse;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherResponse;
import ec.gob.sumak.contracts.works.v1.WorksResponse;
import java.time.Instant;
import java.util.List;

/**
 * Response types of the works contract, built from works-svc messages. A value the contract cannot
 * represent fails the field; nothing is truncated or invented.
 */
final class WorksViews {

  record WorkPublication(String workId, int publicationVersion, int version) {}

  record PaymentVoucher(String certificateRef, String requestRef, String state, int version) {}

  record WorkCard(
      String workId,
      String title,
      String parishRef,
      int publicationVersion,
      Instant publishedAt,
      String incidentRef) {}

  record WorkPage(List<WorkCard> items, String nextCursor) {}

  private WorksViews() {}

  static WorkPublication publication(PublishWorkResponse source) {
    return new WorkPublication(
        source.getWorkRef(),
        Wire.version(source.getPublicationVersion()),
        Wire.version(source.getVersion()));
  }

  static PaymentVoucher voucher(RegisterPaymentVoucherResponse source) {
    return new PaymentVoucher(
        source.getCertificateRef(),
        source.getRequestRef(),
        source.getState(),
        Wire.version(source.getVersion()));
  }

  static WorkPage page(WorksResponse source) {
    var items =
        source.getItemsList().stream()
            .map(
                item ->
                    new WorkCard(
                        item.getWorkRef(),
                        item.getTitle(),
                        item.getParishRef(),
                        Wire.version(item.getPublicationVersion()),
                        // A missing time is not replaced by the epoch; the non-null field fails.
                        item.hasPublishedAt() ? Wire.instant(item.getPublishedAt()) : null,
                        item.getIncidentRef().isEmpty() ? null : item.getIncidentRef()))
            .toList();
    return new WorkPage(items, source.getNextCursor().isEmpty() ? null : source.getNextCursor());
  }
}
