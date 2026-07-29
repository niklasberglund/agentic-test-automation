import type { RunStatus } from "../api/types";

/**
 * Two tones, because there are two outcomes. Plans are not re-planned at runtime, so
 * there is no in-between state where a test passed only after the mapping was rewritten.
 */
const TONE: Record<RunStatus, string> = {
  PASSED: "ok",
  FAILED: "bad",
};

export function RunStatusBadge({ status }: { status: RunStatus }) {
  return <span className={`badge badge--${TONE[status]} mono`}>{status.toLowerCase()}</span>;
}
