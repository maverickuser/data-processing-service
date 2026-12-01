package com.bondplatform.dataprocessing.screener.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The scheduled warm-up of an execution environment's screener copy (LLD section 20.10): reloads it
 * when it is missing or older than {@link ScreenerCopyHolder#WARM_UP_LIFETIME}, so visitors served
 * by this environment never wait for a load.
 */
public class ScreenerWarmUp {

  private static final Logger LOG = LoggerFactory.getLogger(ScreenerWarmUp.class);

  private final ScreenerCopyHolder holder;

  /** Creates the warm-up over the environment's holder. */
  public ScreenerWarmUp(ScreenerCopyHolder holder) {
    this.holder = holder;
  }

  /**
   * Reloads the copy if it is due and logs {@code Screener warm-up} with {@code refreshed}.
   *
   * @return whether this call loaded the copy
   * @throws ScreenerCopyUnavailableException when the load fails; the holder keeps a copy still
   *     within its hour
   */
  public boolean warmUp() {
    boolean refreshed = holder.currentForWarmUp().refreshed();
    LOG.atInfo().addKeyValue("refreshed", refreshed).log("Screener warm-up");
    return refreshed;
  }
}
