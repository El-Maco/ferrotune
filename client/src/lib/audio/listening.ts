import { getClient } from "@/lib/api/client";

const LISTENING_UPDATE_INTERVAL_MS = 60000; // Update every 60 seconds
const MIN_REPORTED_SECONDS = 5;
const SCROBBLE_REQUEST_STALE_MS = 30000;

/** One play of one song, from its first second until the next track starts. */
interface TrackedPlay {
  songId: string;
  /** When the play began; the server keeps one session per song and start. */
  startedAt: number;
  listenedSeconds: number;
}

let currentPlay: TrackedPlay | null = null;
/** Last playback position seen while playing; null while paused. */
let lastSample: { mediaSeconds: number; clockMs: number } | null = null;
// Reports go out one at a time, so the server never sees two first reports of
// one play at once, or an older total after a newer one.
let reportQueue: Promise<void> = Promise.resolve();
let listeningUpdateInterval: ReturnType<typeof setInterval> | null = null;
let pendingScrobbleRequest: {
  requestId: number;
  songId: string;
  startedAtMs: number;
} | null = null;
let nextPendingScrobbleRequestId = 1;

function hasPendingScrobbleRequestForSong(songId: string): boolean {
  if (!pendingScrobbleRequest) {
    return false;
  }

  if (
    Date.now() - pendingScrobbleRequest.startedAtMs >
    SCROBBLE_REQUEST_STALE_MS
  ) {
    pendingScrobbleRequest = null;
    return false;
  }

  return pendingScrobbleRequest.songId === songId;
}

function startPendingScrobbleRequest(songId: string): number {
  const requestId = nextPendingScrobbleRequestId++;
  pendingScrobbleRequest = {
    requestId,
    songId,
    startedAtMs: Date.now(),
  };
  return requestId;
}

function finishPendingScrobbleRequest(requestId: number): void {
  if (pendingScrobbleRequest?.requestId === requestId) {
    pendingScrobbleRequest = null;
  }
}

/** Playback of `songId` started or resumed at `mediaSeconds`. */
export function startListening(songId: string, mediaSeconds: number): void {
  if (currentPlay?.songId !== songId) {
    currentPlay = { songId, startedAt: Date.now(), listenedSeconds: 0 };
  }
  lastSample = { mediaSeconds, clockMs: performance.now() };
}

/**
 * Adds the time listened since the last sample: what both the playback
 * position and the clock advanced. The position alone jumps on seeks, and the
 * clock alone keeps running while a stream hangs or the computer sleeps.
 */
export function trackListening(mediaSeconds: number): void {
  if (!currentPlay || !lastSample) return;
  const clockMs = performance.now();
  currentPlay.listenedSeconds += Math.max(
    0,
    Math.min(
      mediaSeconds - lastSample.mediaSeconds,
      (clockMs - lastSample.clockMs) / 1000,
    ),
  );
  lastSample = { mediaSeconds, clockMs };
}

/** Playback paused at `mediaSeconds`: reports the time listened so far. */
export function pauseListening(mediaSeconds: number): void {
  stopListeningUpdateInterval();
  if (!lastSample) return;
  trackListening(mediaSeconds);
  lastSample = null;
  updateListeningSession();
}

function reportPlay(
  play: TrackedPlay,
  { skipped = false, keepalive = false } = {},
): void {
  if (play.listenedSeconds < MIN_REPORTED_SECONDS) return;
  const client = getClient();
  if (!client) return;

  const report = {
    songId: play.songId,
    startedAt: play.startedAt,
    durationSeconds: Math.round(play.listenedSeconds),
    skipped,
  };
  const send = async () => {
    try {
      await client.logListening(report, { keepalive });
    } catch (err) {
      console.warn("[Audio] Failed to log listening time:", err);
    }
  };
  // A closing page can't wait for earlier reports.
  if (keepalive) {
    void send();
    return;
  }
  reportQueue = reportQueue.then(send);
}

/** Reports the current play's listening time so far. */
function updateListeningSession(): void {
  if (currentPlay) reportPlay(currentPlay);
}

/** The page is closing: reports what the next periodic update would have. */
export function reportListeningOnPageHide(): void {
  if (currentPlay && lastSample) reportPlay(currentPlay, { keepalive: true });
}

/** Starts the periodic listening update interval. */
export function startListeningUpdateInterval(): void {
  // Clear any existing interval
  stopListeningUpdateInterval();

  listeningUpdateInterval = setInterval(() => {
    updateListeningSession();
  }, LISTENING_UPDATE_INTERVAL_MS);
}

/** Stops the periodic listening update interval. */
export function stopListeningUpdateInterval(): void {
  if (listeningUpdateInterval) {
    clearInterval(listeningUpdateInterval);
    listeningUpdateInterval = null;
  }
}

/**
 * Logs the listening time for the current song and resets tracking.
 * Should be called when:
 * - A track ends naturally
 * - User skips to next/previous track
 * - Track changes for any other reason
 *
 * @param skipped - Whether the song was skipped by the user
 */
export function logListeningTimeAndReset(skipped = false): void {
  stopListeningUpdateInterval();
  const play = currentPlay;
  currentPlay = null;
  lastSample = null;
  if (play) reportPlay(play, { skipped });
}

/**
 * Check if the scrobble threshold has been reached and submit a scrobble if so.
 * Shared between native onProgress and web handleTimeUpdate paths.
 */
export function checkAndScrobble(
  state: {
    hasScrobbled: boolean;
    scrobbleThreshold: number;
    currentSong: { id: string } | null;
    queueState: { source?: { type?: string; id?: string | null } } | null;
  },
  duration: number,
  setHasScrobbled: (v: boolean) => void,
  invalidatePlayCountQueries: () => void,
): void {
  const currentSongId = state.currentSong?.id;

  if (
    state.hasScrobbled ||
    duration <= 0 ||
    !currentSongId ||
    hasPendingScrobbleRequestForSong(currentSongId)
  ) {
    return;
  }

  const totalListenedSeconds = currentPlay?.listenedSeconds ?? 0;
  const thresholdSeconds = duration * state.scrobbleThreshold;

  if (totalListenedSeconds >= thresholdSeconds) {
    setHasScrobbled(true);
    const client = getClient();
    if (!client) {
      return;
    }

    const requestId = startPendingScrobbleRequest(currentSongId);

    client
      .scrobble(
        currentSongId,
        undefined,
        true,
        state.queueState?.source?.type,
        state.queueState?.source?.id ?? undefined,
      )
      .then(() => {
        invalidatePlayCountQueries();
      })
      .catch(console.error)
      .finally(() => {
        finishPendingScrobbleRequest(requestId);
      });
  }
}
