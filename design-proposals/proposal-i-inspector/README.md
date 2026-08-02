# I — Inspector (the shipped design, preserved)

Unlike every other folder here, this one is not a proposal for something new. It is a
**snapshot of the web UI as it stood before B2 was implemented** — the dark "inspector"
language the app wore from the beginning, kept so its design elements can be lifted back
out later without checking out an old commit.

Captured at commit `5c69f18` (*Capture a scrollable screen as one stitched view*).

## What's here

| File | What it is |
| --- | --- |
| `inspector.css` | **A byte-identical copy of `web/src/styles.css`** at that commit, rationale comments and all. This is the artifact worth keeping; the pages exist to show it working. |
| `index.html` | the views grid — live device-session strip, view cards, the `scrollable` badge, the hover-revealed delete control |
| `view.html` | view detail — screenshot canvas with element boxes and coordinate readouts, bidirectional hover sync with the element list, the dashed ignored element |
| `runs.html` | the flat execution-run history, exactly as the backend reports it: no launches, no grouping |
| `run.html` | the run storyboard — repository frames with the target boxed, the device capture on the failing step, and a `CALL_TOOL` frame with no screen at all |
| `tools.html` | the domain-tool catalog, including a dimmed stale entry |
| `fonts.css` | swaps the npm `@fontsource-variable` imports for the same two families off a CDN, so the pages render right without a build |
| `mock.css` | fake phone screens and the two bits of React state the static pages fake. **Never lift this back into the app.** |

## The design in one paragraph

An inspector, not a dashboard. The subject's native artifact is a labelled rectangle drawn
over a device screenshot, so the chrome speaks the same language: hairline rectangles,
coordinates and identifiers set in mono, near-black panels, and a **single signal colour**
(`--signal`, orange) reserved for one meaning only — *this is the element you are looking
at*. Run outcomes get their own two tones precisely so they never compete for it. Everything
else stays quiet.

## What it was good at, and what it wasn't

**Good at:** the two places a human does close work — naming elements against a screenshot,
and reading a failed run frame by frame. The canvas, the coordinate readouts, the
hover-both-ways sync and the storyboard all serve one screen at a time, at high fidelity.

**Not good at:** the questions B2 exists to answer. It has no aggregate anywhere — no pass
rate, no trend, no notion of a suite invocation, no way to see that a test started failing
four runs ago. The runs list is a flat log, and a flat log does not scale past a few dozen
rows. That is what the swap to B2 buys, and it is why the two languages could not simply be
merged: a dashboard wants breadth and comparison, an inspector wants depth and precision.

**If you want it back:** the whole visual system is in `inspector.css` and its custom
properties. The pieces most worth stealing, in the order they'd survive a transplant, are
the screenshot canvas (`.canvas`, `.box`, `.box__readout`), the storyboard frames
(`.frame*`), and the mono/eyebrow typographic scale (`--mono`, `.eyebrow`, `.count`).
