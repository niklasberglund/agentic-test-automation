import { useState, type FormEvent } from "react";
import {
  useCaptureScrollingView,
  useCaptureView,
  useDeviceSessions,
  useEndDeviceSession,
  useStartDeviceSession,
} from "../api/hooks";
import type { DeviceSession, ScrollCaptureResult } from "../api/types";

const DEFAULT_APPIUM_URL = "http://127.0.0.1:4723";

function message(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

/**
 * Sits inside the button that is waiting, so the thing you clicked is the thing that
 * shows progress. `aria-hidden` because the button's own label already changes to say
 * what is happening — a screen reader would otherwise announce an unlabelled graphic.
 */
function Spinner() {
  return <span className="spinner" aria-hidden="true" />;
}

/**
 * Why the loop stopped, in the operator's terms — the two non-`EXHAUSTED` endings mean the
 * view is a *prefix* of the screen, and silently reporting them as success would leave
 * someone wondering later why a row they can see on the phone was never captured.
 */
function scrollSummary(result: ScrollCaptureResult): string {
  const got = `${result.framesCaptured} frames · ${result.elementsAdded} elements`;
  switch (result.stoppedBecause) {
    case "EXHAUSTED":
      return `${got} — reached the end of the screen`;
    case "FRAME_LIMIT":
      return `${got} — hit the frame limit, there is probably more below`;
    case "LEFT_THE_SCREEN":
      return `${got} — a swipe navigated away; kept what came before it`;
  }
}

/**
 * The manual counterpart to `crawl snapshot`: open a session, drive the app on the
 * device by hand, and capture the screens worth keeping. The session belongs to the
 * app version, so a capture always has somewhere to land.
 */
export function CapturePanel({ versionId }: { versionId: string }) {
  const sessions = useDeviceSessions();
  const session = sessions.data?.find((s) => s.appVersionId === versionId);

  return session ? (
    <LiveSession session={session} versionId={versionId} />
  ) : (
    <StartSession versionId={versionId} />
  );
}

function StartSession({ versionId }: { versionId: string }) {
  const [expanded, setExpanded] = useState(false);
  const [appiumUrl, setAppiumUrl] = useState(DEFAULT_APPIUM_URL);
  const [appPackage, setAppPackage] = useState("");
  const start = useStartDeviceSession();

  function submit(event: FormEvent) {
    event.preventDefault();
    start.mutate({
      appVersionId: versionId,
      appiumUrl: appiumUrl.trim() || DEFAULT_APPIUM_URL,
      appPackage: appPackage.trim() || null,
    });
  }

  return (
    <form className="capture" onSubmit={submit}>
      <div className="capture__row">
        <span className="eyebrow">Device</span>
        <span className="capture__idle mono">no session</span>
        <button type="submit" className="btn btn--primary" disabled={start.isPending}>
          {start.isPending ? (
            <>
              <Spinner />
              Connecting…
            </>
          ) : (
            "Start session"
          )}
        </button>
        <button type="button" className="btn btn--quiet" onClick={() => setExpanded(!expanded)}>
          {expanded ? "hide options" : "options"}
        </button>
      </div>

      {expanded && (
        <div className="capture__options">
          <label className="capture__option">
            <span className="eyebrow field__label">Appium URL</span>
            <input
              className="inline__input"
              value={appiumUrl}
              onChange={(event) => setAppiumUrl(event.target.value)}
              placeholder={DEFAULT_APPIUM_URL}
            />
          </label>
          <label className="capture__option">
            <span className="eyebrow field__label">App package (optional)</span>
            <input
              className="inline__input"
              value={appPackage}
              onChange={(event) => setAppPackage(event.target.value)}
              placeholder="attach to whatever is on screen"
            />
          </label>
        </div>
      )}

      <p className="capture__msg">
        {start.isError ? (
          <span className="status--error">{message(start.error)}</span>
        ) : (
          <span className="hint">
            Plug in a device with USB debugging on. The backend starts Appium itself if it
            isn't already running.
          </span>
        )}
      </p>
    </form>
  );
}

function LiveSession({ session, versionId }: { session: DeviceSession; versionId: string }) {
  const [slug, setSlug] = useState("");
  const capture = useCaptureView(session.id, versionId);
  const scrollCapture = useCaptureScrollingView(session.id, versionId);
  const end = useEndDeviceSession();

  const named = slug.trim();
  // Both captures drive the same device through the same session lock, so the second
  // request would queue behind the first for however long it runs. Better to say no.
  const busy = capture.isPending || scrollCapture.isPending;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!named) return;
    // Clearing the name is the signal that the capture landed and the next screen
    // needs its own name — the device has moved on by the time you read the result.
    capture.mutate(named, { onSuccess: () => setSlug("") });
  }

  function captureScrolling() {
    if (!named) return;
    scrollCapture.mutate(named, { onSuccess: () => setSlug("") });
  }

  return (
    <form className="capture capture--live" onSubmit={submit}>
      <div className="capture__row">
        <span className="eyebrow">Device</span>
        <span className="capture__live mono">
          <span className="capture__dot" aria-hidden="true" />
          {session.deviceName ?? session.platformName}
        </span>

        <input
          className="inline__input capture__slug"
          value={slug}
          placeholder="name this screen, e.g. login"
          onChange={(event) => setSlug(event.target.value)}
        />
        <button type="submit" className="btn btn--primary" disabled={!named || busy}>
          {capture.isPending ? (
            <>
              <Spinner />
              Capturing…
            </>
          ) : (
            "Capture view"
          )}
        </button>
        {/* Secondary, not primary: most screens fit on the screen, and this one drives the
            app on the device for half a minute. It should be the deliberate choice. */}
        <button
          type="button"
          className="btn"
          disabled={!named || busy}
          onClick={captureScrolling}
          title="Read the screen, scroll, and read again — one view holding the whole screen"
        >
          {scrollCapture.isPending ? (
            <>
              <Spinner />
              Scrolling…
            </>
          ) : (
            "Capture scrollable view"
          )}
        </button>
        <button
          type="button"
          className="btn btn--quiet"
          disabled={end.isPending || busy}
          onClick={() => end.mutate(session.id)}
        >
          {end.isPending ? "Ending…" : "End session"}
        </button>
      </div>

      <p className="capture__msg">
        {/* A capture is not instant — a new screen goes to Claude to be named, which is
            several seconds of nothing. Say what the wait is for, or it reads as a hang. */}
        {capture.isPending ? (
          <span className="hint">
            Reading the screen, then naming its elements with Claude…
          </span>
        ) : scrollCapture.isPending ? (
          // Tens of seconds, and the app visibly moves under the operator's hands. Saying
          // so is what separates "it is working" from "it has hung and grabbed my phone".
          <span className="hint">
            Reading the screen, scrolling it, and reading again — leave the device alone
            until this finishes.
          </span>
        ) : capture.isError ? (
          <span className="status--error">{message(capture.error)}</span>
        ) : scrollCapture.isError ? (
          <span className="status--error">{message(scrollCapture.error)}</span>
        ) : scrollCapture.data ? (
          <span className="capture__ok mono">{scrollSummary(scrollCapture.data)}</span>
        ) : capture.data ? (
          <span className="capture__ok mono">
            {capture.data.created
              ? "captured a new view"
              : "same screen as an existing view — refreshed its capture"}
          </span>
        ) : (
          <span className="hint">
            Navigate the app on the device, then name the screen and capture it.
          </span>
        )}
      </p>
    </form>
  );
}
