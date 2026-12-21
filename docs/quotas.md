# Which agent has room left?

The quota overview shows the time remaining alongside the reset time and refreshes every 30 seconds.

“Check plan” appears on the affected Claude session and in the quota overview. Update the helper to 0.11.1 and open Remaining limits to access billing.

When Claude Code cannot use a subscription, the live terminal shows a billing link. The message alone does not confirm an overdue payment.

At 0%, the host card shows when the model group becomes available again. If several limits are exhausted, the last reset counts. The time is omitted if any required reset is unknown.

Tap **Remaining limits** on a host. The first suggestion shows the model group with the most relative room. Tap a provider for its reset times, individual limits and history. **How to read these limits** opens the guide.

The phone keeps the last reading per host, so the strip and the background appear at once when the app starts, before the helper answers. A kept reading keeps its original time, so an old value stays marked as old until a new reading replaces it.

## Session list and tab picker

A row names only what stops its session, always in the same form: a coloured dot and one line. Red **Out of quota · back 04:58** (or **· reading outdated** when the reading is old), amber **Gemini Models out · others free** when only some models are exhausted. The session stays open either way. While a limit still has room, the row shows no percentage: the numbers live in the strip on the host card and in the quota overview. The reset time covers all exhausted groups. Last known readings never grey out a session.

<img src="screenshots/en-usage.webp" width="350" alt="Sample showing one available and one exhausted Antigravity group">

## The background

Behind the host list and inside the quota sheet the surface breathes 1:1 like the `MarketBackdrop`
of the stocks app, beneath dark frosted-glass cards with a mood-tinted hairline border. When active
agents have more than 20% left, the backdrop glows from above in emerald-mint and warm gold with
light rays, rising mint/gold bokeh sparks and a subtle edge aura — stronger the more headroom
remains. At 20% or less across active tools it burns from below in crimson-orange with flame
tongues, trailing embers and a pulsing red screen edge. When at least one agent still has comfortable
headroom while another runs scarce or empty (or two healthy reserves sit far apart), stocks'
three-layered glowing S-wave seam splits both worlds down the middle: best remaining reserve on the
left, tightest or burning limit on the right. The faster a limit has filled over the last hour, the
faster its side moves. For an agent with several model groups, the group you can still work with
counts, and passed resets clear automatically every 30 seconds. "Remove animations" (Android
accessibility) or battery saver keep it still.

## The tightest limit counts

| Example | Five hours left | Week left | Comparison |
|---|---:|---:|---:|
| Antigravity · Claude and GPT | 95% | 80% | **80%** |
| Claude Code | 58% | 29% | **29%** |
| Codex | 82% | 14% | **14%** |
| Antigravity · Gemini | – | 0% | **None left** |

Bars show the **remaining** share. Codex has 82% left in its short window, but only 14% of its weekly budget. Each percentage refers to a different budget. It cannot tell you how many messages you can send.

- **Green** means over 20% left, **amber** means at most 20% and **red** means at most 5%. A dash means no reading.
- Each model must fit within shared limits as well. The host card shows the best group per tool. Open the sheet to compare groups. Inactive limits and paid extras appear only in the details.
- When several limits are exhausted, the last of their resets determines when the group can return. If any reset time is missing, the return time stays unknown.
- **Last known only** flags cached or old readings. The comparison excludes cached readings, missing timestamps and measurements over 15 minutes old. After a reset, wait for a new reading.
- The recommendation compares all active limits per model group, including shared limits. If a limit is likely to last only halfway to reset, half its remaining share counts. The lowest adjusted share determines the ranking. Without a trend, only current capacity counts. Ties favor weekly coverage, then the earlier reset of the tightest limit. Stale readings and subscription warnings are excluded.
- Weekly forecasts use up to 24 hours since the last reset. They require three readings spanning at least an hour or two spanning at least six hours. Flat usage leaves the forecast open.
- Forecasts are estimates. They require a known reset, growing usage and at least ten minutes of history for five-hour limits or an hour for longer periods. The dashed reference line marks 20% remaining.

The helper reads Claude from Anthropic, Codex from the latest session log and Antigravity via `agy usage`. Sign-in credentials stay on the computer. Enable alerts in Settings for 80% usage and exhaustion.
