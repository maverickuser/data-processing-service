package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.VolumeRead;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Reads the daily BSE volumes of a volume series and one bond's trading behind its chart (LLD
 * section 20.13, decisions 0015 and 0045).
 */
public interface VolumeSource {

  /**
   * Reads a window's BSE market days, the bonds' summed units per day and, when asked, one bond's
   * stored trading per day, all from one snapshot.
   *
   * @param isins the bonds, at least one
   * @param fromExclusive the day before the window's first day
   * @param to the window's last day
   * @param detailed the bond whose trades and yields to read too, or {@code null} for none
   * @return the market days and units of the window, and the trades of {@code detailed}
   * @throws org.springframework.dao.DataAccessException when the read fails
   */
  VolumeRead read(Set<Isin> isins, LocalDate fromExclusive, LocalDate to, @Nullable Isin detailed);
}
