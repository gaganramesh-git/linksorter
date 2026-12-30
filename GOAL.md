# v0 goal (frozen before any rules were written)

The build loop stops only when **every gate passes**, or when the loop budget runs out.
Either way, the result is reported honestly, with scores. The thresholds below must not be
changed to make a run pass.

Run everything with: `source env.sh && gradle :core:test :eval:run :app:assembleDebug :app:lintDebug`

| Gate | Checks | Pass when |
|---|---|---|
| G1 URL handling | `eval/data/url_cases.jsonl`: pull the URL out of shared text, strip tracking params, and build the duplicate key | 100% of cases correct |
| G2 Preview parsing | `eval/data/fixtures/`: real and broken HTML pages, plus X oEmbed JSON | 100% correct, and nothing throws |
| G3 Classification | `eval/data/holdout/holdout.jsonl`: written blind by a separate agent from [SPEC.md](eval/SPEC.md). The rule author never reads it | accuracy ≥ 0.75; precision of confident (non-`unsure`) answers ≥ 0.90; recall ≥ 0.50 for every category except `unsure`; dev accuracy − holdout accuracy ≤ 0.10 |
| G4 Robustness | 2,000 generated junk inputs (empty, huge, emoji, `javascript:`, broken HTML…) | 0 exceptions |
| G5 Rule hygiene | The classifier's rule lists | ≤ 300 keywords in total; no keyword longer than 3 words; URL rules match only host and path *shape*, never a full URL |
| G6 Tamper check | SHA-256 of `SPEC.md`, `GOAL.md` and the holdout file against `eval/MANIFEST.sha256` | All match. A mismatch fails the whole run |
| G7 App builds | `:app:assembleDebug` and `:app:lintDebug` | Build succeeds and lint reports 0 errors |

## Honesty rules for the loop
1. The holdout file is never opened by the rule author. The harness prints only totals for it, never individual items.
2. Tuning happens on `eval/data/dev/` only. The holdout runs only after the dev set passes, at most **5 times**, and each run is logged to `eval/holdout-runs.log`.
3. Loop budget: at most **15** dev iterations. If the gates still fail after that, stop and report the scores.
4. G3 is measured on synthetic data. It's provisional until it's re-run on the user's real saved links.

## Not covered by these gates
These need a real phone and are checked by hand: the share sheet, the save-instantly path, and the daily notification digest.
