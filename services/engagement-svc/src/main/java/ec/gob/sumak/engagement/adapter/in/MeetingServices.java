package ec.gob.sumak.engagement.adapter.in;

import ec.gob.sumak.engagement.application.ConfirmAttendanceService;
import ec.gob.sumak.engagement.application.CreateMeetingService;
import ec.gob.sumak.engagement.application.ManageMeetingActaService;
import ec.gob.sumak.engagement.application.ManageMeetingService;
import ec.gob.sumak.engagement.application.MeetingQueryService;

/** The meeting use cases the gRPC adapter exposes. */
public record MeetingServices(
    CreateMeetingService creation,
    ManageMeetingService management,
    ManageMeetingActaService actas,
    MeetingQueryService queries,
    ConfirmAttendanceService attendance) {}
