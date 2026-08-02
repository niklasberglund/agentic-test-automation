import type { DayBucket } from "../report/derive";
import type { RunSummary } from "../api/types";

/**
 * Pass rate as a bar. Comparable down a column at a glance, which a percentage set in text
 * is not — the eye finds the short bar without reading a single number.
 */
export function RateBar({ rate }: { rate: number }) {
  const tone = rate < 50 ? " ratebar--low" : rate < 85 ? " ratebar--mid" : "";
  return (
    <>
      <span className={`ratebar${tone}`} role="img" aria-label={`${rate} percent passing`}>
        <i style={{ width: `${rate}%` }} />
      </span>{" "}
      <span className="mono">{rate}%</span>
    </>
  );
}

/**
 * One tick per run, oldest on the left. Deliberately not a chart: the question is "how long
 * has this been like this", and ticks answer it without needing an axis or a legend.
 */
export function TrendTicks({ runs }: { runs: RunSummary[] }) {
  return (
    <span className="trend" role="img" aria-label={`last ${runs.length} runs`}>
      {runs.map((run) => (
        <i
          key={run.id}
          className={run.status === "FAILED" ? "f" : undefined}
          title={`${run.status.toLowerCase()} · ${new Date(run.createdAt).toLocaleString()}`}
        />
      ))}
    </span>
  );
}

/**
 * Results per day, stacked. Inline SVG rather than a charting library: four rectangles per
 * bucket is not worth 40 kB of dependency, and this way the bars inherit the theme's colours
 * directly.
 *
 * A day is the axis because the backend has no launch to put there (REPORTINGPLAN.md §1).
 * Days with no runs are absent rather than zero — see `toDayBuckets`.
 */
export function DayChart({ buckets, height = 140 }: { buckets: DayBucket[]; height?: number }) {
  if (buckets.length === 0) return null;

  const width = 640;
  const floor = height - 10;
  // Slots are sized for a full window even when the history is short, so two days of runs
  // draw two normal bars at the left rather than two half-page-wide slabs. Without this a
  // single day fills the card and reads as a bar chart of one enormous thing.
  const bar = width / Math.max(buckets.length, 20);
  const tallest = Math.max(...buckets.map((bucket) => bucket.passed + bucket.failed));

  return (
    <svg
      viewBox={`0 0 ${width} ${height}`}
      // Without this the viewBox's own aspect ratio wins over the height attribute once CSS
      // stretches the SVG to the card's width, and a 90px chart renders 200px tall.
      preserveAspectRatio="none"
      className="chart"
      style={{ height }}
      role="img"
      aria-label="Run results per day"
    >
      {buckets.map((bucket, index) => {
        const total = bucket.passed + bucket.failed;
        const scale = (floor - 6) / tallest;
        const passed = bucket.passed * scale;
        const failed = bucket.failed * scale;
        const x = index * bar + bar * 0.15;
        const w = Math.max(1, bar * 0.7);
        const day = new Date(bucket.day).toLocaleDateString();

        return (
          <g key={bucket.day}>
            <title>{`${day} · ${bucket.passed} passed, ${bucket.failed} failed of ${total}`}</title>
            <rect x={x} y={floor - passed} width={w} height={passed} rx="2" fill="var(--ok)" />
            <rect
              x={x}
              y={floor - passed - failed}
              width={w}
              height={failed}
              rx="2"
              fill="var(--bad)"
            />
          </g>
        );
      })}
      <line x1="0" y1={floor} x2={width} y2={floor} stroke="var(--line)" />
    </svg>
  );
}
