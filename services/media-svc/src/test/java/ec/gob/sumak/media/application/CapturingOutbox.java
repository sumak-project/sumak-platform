package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.EventOutbox;
import ec.gob.sumak.media.application.port.MediaEvent;
import java.util.ArrayList;
import java.util.List;

final class CapturingOutbox implements EventOutbox {
  final List<MediaEvent> events = new ArrayList<>();

  @Override
  public void add(MediaEvent event) {
    events.add(event);
  }
}
