package com.bondplatform.dataprocessing.publication.domain;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * One guarantee of a security, as observed in the source (LLD section 15.8, decision 0022). Every
 * value is optional. The guarantor's name and nature may identify a person, so a caller never logs
 * or sends them; this record keeps them out of its text form.
 *
 * @param guaranteedBy who gave the guarantee
 * @param guaranteeNature {@code Corporate}, {@code Goverment} or {@code Personal}, as NSDL sends it
 * @param otherDetails further free text
 * @param guaranteePercent the guaranteed share, an exact non-negative number
 */
public record Guarantee(
    @Nullable String guaranteedBy,
    @Nullable String guaranteeNature,
    @Nullable String otherDetails,
    @Nullable BigDecimal guaranteePercent) {

  /** Returns a text that holds no value, so no log line can carry a guarantor. */
  @Override
  public String toString() {
    return "Guarantee[withheld]";
  }
}
