# G2 design critique, round 1 (summary of the design-critic report)
Verdict: changes needed.
- C1 blocking: price tile says "No trade" when traded days have no close; lastPrice date not shown.
- C2 blocking: phone date labels can land on adjacent days and overlap (AC-3).
- C3 blocking: desktop/tablet daily labels do not fit at the 12 px minimum token; no overlap test there.
- C4 required: no injected failure on the new database read.
- C5 required: retired/affected web tests and catalogue rows incomplete (I-WEB-19, styles.test, others).
- C6-C12 suggestions: lint rule vs `value` fields; who builds the chart and passes the range; turnover unit/format;
  touch picking/drag; one warning per request for unreadable repairs; locale for compact labels; response size estimate.
- C13-C15 questions for the owner: label density; removing usual-range band and statistics sentence; [skip ci] on documents PRs.
