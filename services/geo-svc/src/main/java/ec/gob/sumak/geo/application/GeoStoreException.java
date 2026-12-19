package ec.gob.sumak.geo.application;

/** The store is unavailable or refused the operation; the work can be tried again. */
public class GeoStoreException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public GeoStoreException(String message, Throwable cause) {
    super(message, cause);
  }
}
