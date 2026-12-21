package com.bondplatform.dataprocessing.architecture.fixture.featureban.screener;

import com.bondplatform.dataprocessing.architecture.fixture.featureban.bondyield.Yields;

/** Breaks U-ARCH-02: the screener depends on the bond yield feature. */
public class ScreenerUsingYields {
  Yields yields = new Yields();
}
