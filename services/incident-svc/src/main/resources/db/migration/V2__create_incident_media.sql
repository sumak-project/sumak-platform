-- SCRUM-376: media references attached to an incident (at most 5, enforced by the domain).
-- media_id references media-svc by value only: no cross-service foreign key. Ownership of the media
-- is not verified here (open gap, see the service README).
CREATE TABLE incident_media (
    incident_id UUID NOT NULL REFERENCES incident (id),
    media_id UUID NOT NULL,
    position SMALLINT NOT NULL,
    PRIMARY KEY (incident_id, media_id),
    CONSTRAINT uq_incident_media_position UNIQUE (incident_id, position),
    CONSTRAINT ck_incident_media_position CHECK (position BETWEEN 0 AND 4)
);
