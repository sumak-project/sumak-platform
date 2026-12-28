package ec.gob.sumak.media.domain;

import java.time.Instant;

/**
 * Capture date and coordinates read from the EXIF data of the original photo. Internal only: it is
 * kept in the media record for authorized internal reads and is never part of a public copy
 * (RF-MEDIA-06). {@code toString} redacts it so a log line cannot leak the exact position.
 */
public record CaptureMetadata(Instant capturedAt, Double latitude, Double longitude) {
  public CaptureMetadata {
    if ((latitude == null) != (longitude == null)) {
      throw new IllegalArgumentException("latitude and longitude come together");
    }
    if (latitude != null && (latitude < -90 || latitude > 90)) {
      throw new IllegalArgumentException("latitude out of range");
    }
    if (longitude != null && (longitude < -180 || longitude > 180)) {
      throw new IllegalArgumentException("longitude out of range");
    }
  }

  @Override
  public String toString() {
    return "CaptureMetadata[redacted]";
  }
}
