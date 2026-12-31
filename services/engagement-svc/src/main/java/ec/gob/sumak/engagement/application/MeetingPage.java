package ec.gob.sumak.engagement.application;

import java.util.List;

/** One page of meetings; {@code nextToken} is empty on the last page. */
public record MeetingPage(List<MeetingEntry> items, String nextToken) {
  public MeetingPage {
    items = List.copyOf(items);
  }
}
