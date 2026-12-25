package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Test case U-SCR-13: a screener row's invariants (LLD sections 20.6 and 20.7). */
class ScreenerBondTest {

  private static final LastTrade TRADE =
      new LastTrade(LocalDate.parse("2026-11-27"), null, null, null);

  @Test
  void rejectsLeadRatingWithoutNotch() {
    ScreenerRating withdrawn = ScreenerRating.of("ICRA Limited", "WITHDRAWN", null, null);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> bond(withdrawn, List.of(withdrawn), Set.of()))
        .withMessage("A lead rating must have a notch");
  }

  @Test
  void copiesItsCollectionsUnmodifiably() {
    ScreenerRating lead = ScreenerRating.of("CRISIL Ratings Limited", "CRISIL AAA", null, null);
    List<ScreenerRating> ratings = new ArrayList<>(List.of(lead));
    Set<RatingAgencyGroup> ratedBy = new HashSet<>(Set.of(RatingAgencyGroup.CRISIL));

    ScreenerBond bond = bond(lead, ratings, ratedBy);
    ratings.clear();
    ratedBy.add(RatingAgencyGroup.ICRA);

    assertThat(bond.ratings()).containsExactly(lead);
    assertThat(bond.ratedBy()).containsExactly(RatingAgencyGroup.CRISIL);
    assertThat(bond.grade()).isEqualTo(RatingGrade.AAA);
    assertThatThrownBy(() -> bond.ratedBy().add(RatingAgencyGroup.CARE))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> bond.ratings().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void isUnratedWithoutLeadRating() {
    ScreenerBond bond = bond(null, List.of(), Set.of());

    assertThat(bond.grade()).isEqualTo(RatingGrade.UNRATED);
    assertThat(bond.ratedBy()).isEmpty();
  }

  private static ScreenerBond bond(
      @Nullable ScreenerRating lead, List<ScreenerRating> ratings, Set<RatingAgencyGroup> ratedBy) {
    return new ScreenerBond(
        Isin.of("INE831R08076"),
        null,
        null,
        lead,
        ratings,
        ratedBy,
        null,
        null,
        InterestFrequency.OTHER,
        Structure.NOT_KNOWN,
        null,
        false,
        TRADE,
        ScreenerRowBuilderTest.volumes(),
        Backing.NOT_KNOWN,
        RepaymentPriority.NOT_KNOWN,
        IssuerType.NOT_KNOWN,
        false,
        false,
        YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
        null,
        null,
        List.of(),
        null,
        TaxTreatment.NOT_KNOWN,
        SharesListed.NOT_KNOWN,
        null);
  }
}
