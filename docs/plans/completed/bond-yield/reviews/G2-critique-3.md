# G2 design critique, round 3 (2026-12-20): clean

N1-N8 resolved; no blocking or required findings.
Suggestions: R1 the redemption-date exemption from moved-payment clustering also covers full redemptions (a maturity moved under 15 days refuses the bond); R2 "latest recorded wins" fails if a payment moves back, or a real payment is added within 15 days.
For the owner at G2 (not blocking): about 5 of 51 calibrated bonds more than 25 bp from BSE's yield (one zero-coupon with an omitted premium shows 0.17% against 10%); about 2.4% of traded bond-days refused by the face-value check (band 0.5-5x); the calculation-error alarm notifies no one until alert_email is set; settlement next weekday cannot be distinguished from T+0.
