package ec.gob.sumak.media.processor.port;

public interface DeduplicationPort {
  boolean claim(String deduplicationId);

  void release(String deduplicationId);
}
