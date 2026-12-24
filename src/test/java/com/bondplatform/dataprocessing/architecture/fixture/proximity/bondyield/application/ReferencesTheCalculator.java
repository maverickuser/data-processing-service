package com.bondplatform.dataprocessing.architecture.fixture.proximity.bondyield.application;

import com.bondplatform.dataprocessing.architecture.fixture.proximity.bondyield.domain.BondYieldCalculator;
import java.util.function.Function;

/** Breaks U-ARCH-05 through a method reference. */
public class ReferencesTheCalculator {
  public Function<String, String> record(BondYieldCalculator calculator) {
    return calculator::calculate;
  }
}
