# redemption-units: requirement (G1, owner answers 2026-12-25)

Yield calculator only; stored data, bond page, contracts and web unchanged. One new calculation version (after version 4, decision 0032), one owner recompute (not 20:00-22:00 IST). Never auto-correct NSDL day/month swaps. No bond that computes today may change.

1. Mixed units (INE549K07IV3, INE039A09OH9, INE039A09OX6, INE818W08115, INE818W08123, INE0LWH07179, INE836B07857): read one bond as repaying face value only if redemption = k x face with k a whole number above 5, every coupon matches the coupon rate on one bond, exactly one final redemption, nothing repaid, and a market-price sanity bound holds. Reverses AC-B2 of decision 0031's requirement. Single-row schedules (INE530B08110, INE321N07418) stay refused.
2. Already-repaid issue-level (INE540P07343, 07467, 07384): scale when the latest repaid row's new_face_value equals the day's face value and every repayment / face-value drop gives the same k.
3. Ignore a redemption record date more than 60 days before its due date; a tie wholly before the current accrual period does not refuse (INE020B07IG5, IH3, INE549K07DU6).
4. Final repayment vs maturity tolerance 14 -> 16 days; INE741K07504 must stay without a yield (e.g. zero-coupon redemption below face -> Not yet published).
Defaults taken (recommended, not asked): INE540P07509 stays refused; missing partial amounts show "Not yet published".
Undetermined (need stored rows): INE918K07FU8, INE06WU07098, INE296Q07100 and the other unexported bonds.
Analysis: agent report 2026-12-25; simulation sim.py in the session scratchpad.
