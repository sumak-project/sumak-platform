package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Default when no bucket is configured: every call fails, so no upload is authorized without a real
 * store. It holds no vendor code.
 */
final class UnavailableStorageGateway implements StorageGateway {
  private static final Logger LOG = LoggerFactory.getLogger(UnavailableStorageGateway.class);

  @Override
  public UploadTarget issueUploadTarget(UploadSpec spec) {
    LOG.atError()
        .addKeyValue("operation", "storage_issue_upload_target")
        .addKeyValue("error_code", "STORAGE_NOT_CONFIGURED")
        .log("no storage adapter is configured");
    throw new StorageUnavailableException();
  }

  @Override
  public Optional<StoredObject> inspect(String bucketClass, String objectKey) {
    LOG.atError()
        .addKeyValue("operation", "storage_inspect")
        .addKeyValue("error_code", "STORAGE_NOT_CONFIGURED")
        .log("no storage adapter is configured");
    throw new StorageUnavailableException();
  }

  @Override
  public DownloadTarget issueDownloadTarget(
      String bucketClass, String objectKey, java.time.Instant expiresAt) {
    LOG.atError()
        .addKeyValue("operation", "storage_issue_download_target")
        .addKeyValue("error_code", "STORAGE_NOT_CONFIGURED")
        .log("no storage adapter is configured");
    throw new StorageUnavailableException();
  }

  @Override
  public void abort(String bucketClass, String objectKey) {
    LOG.atError()
        .addKeyValue("operation", "storage_abort")
        .addKeyValue("error_code", "STORAGE_NOT_CONFIGURED")
        .log("no storage adapter is configured");
    throw new StorageUnavailableException();
  }
}
