package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.DailyVolumes;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.Set;

/** Reads the daily BSE volumes of a volume series (LLD section 20.13, decision 0015). */
public interface VolumeSource {

  /**
   * Reads a window's BSE market days and the bonds' summed units per day.
   *
   * @param isins the bonds, at least one
   * @param fromExclusive the day before the window's first day
   * @param to the window's last day
   * @return the market days and units of the window
   * @throws org.springframework.dao.DataAccessException when the read fails
   */
  DailyVolumes read(Set<Isin> isins, LocalDate fromExclusive, LocalDate to);
}
