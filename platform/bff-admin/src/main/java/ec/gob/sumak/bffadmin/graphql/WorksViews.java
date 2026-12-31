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

  record WorkChange(String workId, int publicationVersion, int version) {}

  record WorkCard(
      String workId,
      String title,
      String parishRef,
      int publicationVersion,
      Instant publishedAt,
      String incidentRef,
      int version,
      String status,
      String cup,
      String description,
      String titleKi,
      String descriptionKi,
      String programRef,
      String budgetLineRef,
      String sectorName,
      String sectorNameKi,
      String categoryName,
      String categoryNameKi,
      String workType,
      int fiscalYear,
      String plannedStart,
      String plannedEnd,
      int termMonths,
      String plannedAmount,
      String remainingAmount,
      double physicalProgress,
      double financialProgress,
      String supervisorName,
      int phase,
      boolean carryover) {}

  record WorkPage(List<WorkCard> items, String nextCursor) {}

  private WorksViews() {}

  static WorkPublication publication(PublishWorkResponse source) {
    return new WorkPublication(
        source.getWorkRef(),
        Wire.version(source.getPublicationVersion()),
        Wire.version(source.getVersion()));
  }

  static WorkChange change(ec.gob.sumak.contracts.works.v1.WorkChangeResponse source) {
    return new WorkChange(
        source.getWorkRef(),
        Wire.version(source.getPublicationVersion()),
        Wire.version(source.getVersion()));
  }

  private static String optional(String value) {
    return value.isEmpty() ? null : value;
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
                        item.getIncidentRef().isEmpty() ? null : item.getIncidentRef(),
                        Wire.version(item.getVersion()),
                        item.getStatus(),
                        item.getCup(),
                        item.getDescription(),
                        optional(item.getTitleKi()),
                        optional(item.getDescriptionKi()),
                        item.getProgramRef(),
                        item.getBudgetLineRef(),
                        item.getSectorName(),
                        optional(item.getSectorNameKi()),
                        item.getCategoryName(),
                        optional(item.getCategoryNameKi()),
                        item.getWorkType(),
                        item.getFiscalYear(),
                        item.getPlannedStart(),
                        item.getPlannedEnd(),
                        item.getTermMonths(),
                        item.getPlannedAmount(),
                        item.getRemainingAmount(),
                        item.getPhysicalProgress(),
                        item.getFinancialProgress(),
                        item.getSupervisorName(),
                        item.getPhase(),
                        item.getCarryover()))
            .toList();
    return new WorkPage(items, source.getNextCursor().isEmpty() ? null : source.getNextCursor());
  }
}
