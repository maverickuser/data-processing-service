package com.bondplatform.dataprocessing.architecture.fixture.featureban.publication;

import com.bondplatform.dataprocessing.architecture.fixture.featureban.screener.ScreenerRows;

/** Breaks U-ARCH-02: the publication names a screener type instead of holding text. */
public class PublicationUsingScreener {
  ScreenerRows rows = new ScreenerRows();
}
