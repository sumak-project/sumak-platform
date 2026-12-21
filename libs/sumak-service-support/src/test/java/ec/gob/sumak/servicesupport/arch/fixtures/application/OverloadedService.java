package ec.gob.sumak.servicesupport.arch.fixtures.application;

/** Violating service, only for the negative checks. */
public final class OverloadedService {

  public OverloadedService(
      String d0,
      String d1,
      String d2,
      String d3,
      String d4,
      String d5,
      String d6,
      String d7,
      String d8,
      String d9) {}

  public void m0() {}

  public void m1() {}

  public void m2() {}

  public void m3() {}

  public void m4() {
    throw new UnsupportedOperationException();
  }
}
