package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;

/**
 * The copy a call of {@link ScreenerCopyHolder} serves from.
 *
 * @param copy the current copy
 * @param refreshed whether this call loaded it
 */
public record HeldScreenerCopy(ScreenerCopy copy, boolean refreshed) {}
