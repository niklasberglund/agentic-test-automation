import { useState, type FormEvent } from "react";
import {
  useCaptureView,
  useDeviceSessions,
  useEndDeviceSession,
  useStartDeviceSession,
} from "../api/hooks";
import type { DeviceSession } from "../api/types";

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
  const end = useEndDeviceSession();

  function submit(event: FormEvent) {
    event.preventDefault();
    const trimmed = slug.trim();
    if (!trimmed) return;
    // Clearing the name is the signal that the capture landed and the next screen
    // needs its own name — the device has moved on by the time you read the result.
    capture.mutate(trimmed, { onSuccess: () => setSlug("") });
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
        <button
          type="submit"
          className="btn btn--primary"
          disabled={!slug.trim() || capture.isPending}
        >
          {capture.isPending ? (
            <>
              <Spinner />
              Capturing…
            </>
          ) : (
            "Capture view"
          )}
        </button>
        <button
          type="button"
          className="btn btn--quiet"
          disabled={end.isPending}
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
        ) : capture.isError ? (
          <span className="status--error">{message(capture.error)}</span>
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
