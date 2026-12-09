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

/**
 * Listening time of one player's plays. The tab's own audio uses
 * [localListening]; a Cast receiver gets its own tracker, so the tab's track
 * loader (which follows the shared queue even while casting) never ends or
 * resets a play on the receiver.
 */
export class ListeningTracker {
  private currentPlay: TrackedPlay | null = null;
  /** Last playback position seen while playing; null while paused. */
  private lastSample: { mediaSeconds: number; clockMs: number } | null = null;
  // Reports go out one at a time, so the server never sees two first reports
  // of one play at once, or an older total after a newer one.
  private reportQueue: Promise<void> = Promise.resolve();
  private updateInterval: ReturnType<typeof setInterval> | null = null;

  /** Seconds listened in the current play. */
  get listenedSeconds(): number {
    return this.currentPlay?.listenedSeconds ?? 0;
  }

  /** Playback of `songId` started or resumed at `mediaSeconds`. */
  start(songId: string, mediaSeconds: number): void {
    if (this.currentPlay?.songId !== songId) {
      this.currentPlay = { songId, startedAt: Date.now(), listenedSeconds: 0 };
    }
    this.lastSample = { mediaSeconds, clockMs: performance.now() };
  }

  /**
   * Adds the time listened since the last sample: what both the playback
   * position and the clock advanced. The position alone jumps on seeks, and
   * the clock alone keeps running while a stream hangs or the computer sleeps.
   */
  track(mediaSeconds: number): void {
    if (!this.currentPlay || !this.lastSample) return;
    const clockMs = performance.now();
    this.currentPlay.listenedSeconds += Math.max(
      0,
      Math.min(
        mediaSeconds - this.lastSample.mediaSeconds,
        (clockMs - this.lastSample.clockMs) / 1000,
      ),
    );
    this.lastSample = { mediaSeconds, clockMs };
  }

  /** Playback paused at `mediaSeconds`: reports the time listened so far. */
  pause(mediaSeconds: number): void {
    this.stopUpdateInterval();
    if (!this.lastSample) return;
    this.track(mediaSeconds);
    this.lastSample = null;
    this.reportCurrent();
  }

  /** The page is closing: reports what the next periodic update would have. */
  reportOnPageHide(): void {
    if (this.currentPlay && this.lastSample) {
      this.report(this.currentPlay, { keepalive: true });
    }
  }

  /** Starts the periodic listening update interval. */
  startUpdateInterval(): void {
    this.stopUpdateInterval();
    this.updateInterval = setInterval(
      () => this.reportCurrent(),
      LISTENING_UPDATE_INTERVAL_MS,
    );
  }

  stopUpdateInterval(): void {
    if (this.updateInterval) {
      clearInterval(this.updateInterval);
      this.updateInterval = null;
    }
  }

  /**
   * Logs the listening time for the current song and resets tracking: the
   * track ended, was skipped, or changed for any other reason.
   */
  finish(skipped = false): void {
    this.stopUpdateInterval();
    const play = this.currentPlay;
    this.currentPlay = null;
    this.lastSample = null;
    if (play) this.report(play, { skipped });
  }

  /**
   * Follows playback from status samples (a Cast receiver): a new song ends
   * the previous play, samples while playing add the time listened, and a
   * pause reports it.
   */
  observe(
    songId: string | null,
    mediaSeconds: number,
    isPlaying: boolean,
  ): void {
    if (this.currentPlay && this.currentPlay.songId !== songId) {
      this.finish();
    }
    if (!songId || !isPlaying) {
      this.pause(mediaSeconds);
      return;
    }
    if (this.currentPlay && this.lastSample) {
      this.track(mediaSeconds);
      return;
    }
    this.start(songId, mediaSeconds);
    this.startUpdateInterval();
  }

  private reportCurrent(): void {
    if (this.currentPlay) this.report(this.currentPlay);
  }

  private report(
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
    this.reportQueue = this.reportQueue.then(send);
  }
}

/** The tab's own audio. */
export const localListening = new ListeningTracker();

export const startListening = (songId: string, mediaSeconds: number) =>
  localListening.start(songId, mediaSeconds);
export const trackListening = (mediaSeconds: number) =>
  localListening.track(mediaSeconds);
export const pauseListening = (mediaSeconds: number) =>
  localListening.pause(mediaSeconds);
export const reportListeningOnPageHide = () =>
  localListening.reportOnPageHide();
export const startListeningUpdateInterval = () =>
  localListening.startUpdateInterval();
export const stopListeningUpdateInterval = () =>
  localListening.stopUpdateInterval();
/** See [ListeningTracker.finish]. */
export const logListeningTimeAndReset = (skipped = false) =>
  localListening.finish(skipped);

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
  tracker: ListeningTracker = localListening,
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

  const totalListenedSeconds = tracker.listenedSeconds;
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
