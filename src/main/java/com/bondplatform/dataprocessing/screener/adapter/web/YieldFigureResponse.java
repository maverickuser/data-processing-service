package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * One yield figure as the screener sends it (LLD sections 20.7 and 20.12, decision 0020): the
 * decimal yield as stored, its percentage worked out here for display, and the reason it has no
 * value. A figure with a reason sends no value and no percentage, {@link YieldReason#OUT_OF_RANGE}
 * included, so a data condition is never a 0.
 *
 * @param value the decimal yield (0.05 is 5%) at its stored scale, or {@code null}
 * @param percent the value times 100 rounded half up to 2 decimal places, or {@code null}
 * @param reason why there is no value, or {@code null}
 */
record YieldFigureResponse(
    @Nullable BigDecimal value, @Nullable BigDecimal percent, @Nullable YieldReason reason) {

  /** Maps a stored figure; the value is sent only while there is no reason. */
  static YieldFigureResponse of(YieldFigure figure) {
    BigDecimal value = figure.reason() == null ? figure.value() : null;
    return new YieldFigureResponse(value, figure.shownPercent(), figure.reason());
  }
}
