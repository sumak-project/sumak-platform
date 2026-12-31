package ec.gob.sumak.engagement.application;

/** Offset page tokens: the token is the offset of the next page, empty for the first. */
final class PageTokens {
  static final int MAX_PAGE_SIZE = 50;

  private PageTokens() {}

  static void requirePageSize(int pageSize) {
    if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("page size out of range");
    }
  }

  static int offset(String token) {
    if (token == null || token.isEmpty()) {
      return 0;
    }
    try {
      int value = Integer.parseInt(token);
      if (value < 0) {
        throw new IllegalArgumentException("invalid page token");
      }
      return value;
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("invalid page token", invalid);
    }
  }
}
