package ec.gob.sumak.media.domain;

/** Life of a media object: PENDING, UPLOADED, QUARANTINED, then READY or REJECTED, then DELETED. */
public enum MediaStatus {
  PENDING,
  UPLOADED,
  QUARANTINED,
  READY,
  REJECTED,
  DELETED
}
