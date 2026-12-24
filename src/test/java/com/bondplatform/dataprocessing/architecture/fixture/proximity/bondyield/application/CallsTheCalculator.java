package com.bondplatform.dataprocessing.architecture.fixture.proximity.bondyield.application;

import com.bondplatform.dataprocessing.architecture.fixture.proximity.bondyield.domain.BondYieldCalculator;

/** Breaks U-ARCH-05: writes a figure without the proximity rule. */
public class CallsTheCalculator {
  public String record(BondYieldCalculator calculator) {
    return calculator.calculate("prices");
  }
}
