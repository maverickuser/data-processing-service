package com.bondplatform.dataprocessing.architecture.fixture.featureban.publication;

import com.bondplatform.dataprocessing.architecture.fixture.featureban.bondyield.Yields;

/** Breaks U-ARCH-02: the publication names a bond yield type instead of declaring a port. */
public class PublicationUsingYields {
  Yields yields = new Yields();
}
