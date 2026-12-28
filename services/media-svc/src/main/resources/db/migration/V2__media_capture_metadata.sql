-- SCRUM-373: EXIF capture data of the original photo (RF-MEDIA-06). Internal only: these columns are
-- read through internal paths and are never copied to a public copy, an event or a log.
-- Applied migrations are never edited; recovery is roll-forward only.

ALTER TABLE media_object
    ADD COLUMN captured_at TIMESTAMPTZ,
    ADD COLUMN capture_latitude DOUBLE PRECISION,
    ADD COLUMN capture_longitude DOUBLE PRECISION,
    ADD CONSTRAINT ck_media_object_capture_position CHECK (
        (capture_latitude IS NULL) = (capture_longitude IS NULL)),
    ADD CONSTRAINT ck_media_object_capture_latitude CHECK (
        capture_latitude IS NULL OR capture_latitude BETWEEN -90 AND 90),
    ADD CONSTRAINT ck_media_object_capture_longitude CHECK (
        capture_longitude IS NULL OR capture_longitude BETWEEN -180 AND 180);
