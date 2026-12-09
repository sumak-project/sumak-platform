package software.amazon.awssdk.services.cloudwatch;

/** Test-only stub of a vendor package name; lets the negative ArchUnit test compile offenders. */
public final class CloudWatchClient {
  private CloudWatchClient() {}

  public static CloudWatchClient create() {
    return new CloudWatchClient();
  }
}
