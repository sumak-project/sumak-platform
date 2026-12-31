package ec.gob.sumak.engagement.adapter.in;

import ec.gob.sumak.engagement.application.ConfirmAttendanceService;
import ec.gob.sumak.engagement.application.CreateMeetingService;
import ec.gob.sumak.engagement.application.InMemoryStores;
import ec.gob.sumak.engagement.application.ManageMeetingActaService;
import ec.gob.sumak.engagement.application.ManageMeetingService;
import ec.gob.sumak.engagement.application.MeetingQueryService;
import java.time.Clock;

/** Builds the meeting use cases over the in-memory ports for the gRPC contract tests. */
final class MeetingGrpcFixtures {
  private MeetingGrpcFixtures() {}

  static MeetingServices services(InMemoryStores stores, Clock clock) {
    return new MeetingServices(
        new CreateMeetingService(
            stores.meetingRepository, stores.idempotency, stores.unitOfWork, clock),
        new ManageMeetingService(
            stores.meetingRepository, stores.idempotency, stores.unitOfWork, stores.outbox, clock),
        new ManageMeetingActaService(
            stores.meetingRepository, stores.idempotency, stores.unitOfWork, stores.outbox, clock),
        new MeetingQueryService(stores.meetingCatalog, clock),
        new ConfirmAttendanceService(
            stores.meetingRepository, stores.attendance, stores.unitOfWork, clock));
  }
}
