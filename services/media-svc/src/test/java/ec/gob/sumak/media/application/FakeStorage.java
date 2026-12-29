package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Test double of the storage port; it returns a fake opaque target and a configurable object. */
final class FakeStorage implements StorageGateway {
  final List<UploadSpec> issued = new ArrayList<>();
  Optional<StoredObject> stored = Optional.empty();
  final List<String> aborted = new ArrayList<>();
  boolean down;

  @Override
  public UploadTarget issueUploadTarget(UploadSpec spec) {
    if (down) {
      throw new StorageUnavailableException();
    }
    issued.add(spec);
    return new UploadTarget("fake-target-" + issued.size());
  }

  @Override
  public Optional<StoredObject> inspect(String bucketClass, String objectKey) {
    if (down) {
      throw new StorageUnavailableException();
    }
    return stored;
  }

  @Override
  public DownloadTarget issueDownloadTarget(
      String bucketClass, String objectKey, java.time.Instant expiresAt) {
    if (down) {
      throw new StorageUnavailableException();
    }
    return new DownloadTarget("fake-download");
  }

  @Override
  public void abort(String bucketClass, String objectKey) {
    if (down) {
      throw new StorageUnavailableException();
    }
    aborted.add(objectKey);
  }
}
