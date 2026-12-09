/**
 * Listening history for plays on a Cast receiver. The tab's own audio is
 * paused while casting, so the sender records the receiver's plays from its
 * status. The Cast SDK is replaced by a scriptable fake receiver.
 */

import type { Page } from "@playwright/test";
import {
  test,
  expect,
  playFirstSong,
  resetState,
  waitForPlayerReady,
  type ServerInfo,
} from "./fixtures";
import { pausePlayback } from "./app-helpers";

interface FakeCastControls {
  songId(): string | null;
  playerState(): string;
  positionSeconds(): number;
  finish(): void;
}

declare global {
  interface Window {
    __fakeCast: FakeCastControls;
  }
}

/** A Cast sender SDK whose receiver plays in real time and never fetches media. */
const FAKE_CAST_SDK = `
(() => {
  const CastState = {
    NO_DEVICES_AVAILABLE: "NO_DEVICES_AVAILABLE",
    NOT_CONNECTED: "NOT_CONNECTED",
    CONNECTING: "CONNECTING",
    CONNECTED: "CONNECTED",
  };
  const SessionState = {
    SESSION_STARTED: "SESSION_STARTED",
    SESSION_ENDED: "SESSION_ENDED",
    NO_SESSION: "NO_SESSION",
  };
  const PlayerState = {
    IDLE: "IDLE",
    PLAYING: "PLAYING",
    PAUSED: "PAUSED",
    BUFFERING: "BUFFERING",
  };
  const IdleReason = { FINISHED: "FINISHED", CANCELLED: "CANCELLED" };

  let castState = CastState.NOT_CONNECTED;
  let session = null;
  let nextMediaSessionId = 1;
  const listeners = new Map();

  function emit(type, data) {
    for (const listener of listeners.get(type) ?? []) listener(data);
  }

  class Media {
    constructor(mediaInfo, startTime, autoplay) {
      this.media = mediaInfo;
      this.mediaSessionId = nextMediaSessionId++;
      this.idleReason = null;
      this.updateListeners = new Set();
      this.basePosition = startTime;
      this.startedAt = performance.now();
      this.playerState = autoplay ? PlayerState.PLAYING : PlayerState.PAUSED;
    }
    getEstimatedTime() {
      if (this.playerState !== PlayerState.PLAYING) return this.basePosition;
      return this.basePosition + (performance.now() - this.startedAt) / 1000;
    }
    setState(playerState, idleReason = null) {
      this.basePosition = this.getEstimatedTime();
      this.startedAt = performance.now();
      this.playerState = playerState;
      this.idleReason = idleReason;
      this.notify();
    }
    notify() {
      const alive = this.playerState !== PlayerState.IDLE;
      for (const listener of this.updateListeners) listener(alive);
    }
    addUpdateListener(listener) { this.updateListeners.add(listener); }
    removeUpdateListener(listener) { this.updateListeners.delete(listener); }
    play(_request, ok) { this.setState(PlayerState.PLAYING); ok(); }
    pause(_request, ok) { this.setState(PlayerState.PAUSED); ok(); }
    stop(_request, ok) { this.setState(PlayerState.IDLE, IdleReason.CANCELLED); ok(); }
    seek(request, ok) {
      this.basePosition = request.currentTime;
      this.startedAt = performance.now();
      this.notify();
      ok();
    }
  }

  class Session {
    constructor() { this.media = null; }
    getCastDevice() { return { friendlyName: "Fake TV" }; }
    getMediaSession() { return this.media; }
    async loadMedia(request) {
      if (this.media) this.media.updateListeners.clear();
      this.media = new Media(request.media, request.currentTime ?? 0, request.autoplay !== false);
    }
    async setVolume() {}
    async setMute() {}
    endSession() {
      session = null;
      castState = CastState.NOT_CONNECTED;
      emit("SESSION_STATE_CHANGED", { sessionState: SessionState.SESSION_ENDED });
      emit("CAST_STATE_CHANGED", { castState });
    }
  }

  const context = {
    setOptions() {},
    getCastState() { return castState; },
    addEventListener(type, listener) {
      if (!listeners.has(type)) listeners.set(type, new Set());
      listeners.get(type).add(listener);
    },
    removeEventListener(type, listener) { listeners.get(type)?.delete(listener); },
    getCurrentSession() { return session; },
    async requestSession() {
      session = new Session();
      castState = CastState.CONNECTED;
      emit("SESSION_STATE_CHANGED", { sessionState: SessionState.SESSION_STARTED });
      emit("CAST_STATE_CHANGED", { castState });
    },
  };

  class MediaInfo {
    constructor(contentId, contentType) {
      this.contentId = contentId;
      this.contentType = contentType;
    }
  }
  class LoadRequest {
    constructor(media) {
      this.media = media;
      this.autoplay = true;
      this.currentTime = 0;
    }
  }
  class Empty {}

  window.chrome = window.chrome ?? {};
  window.chrome.cast = {
    AutoJoinPolicy: { ORIGIN_SCOPED: "ORIGIN_SCOPED" },
    Image: class { constructor(url) { this.url = url; } },
    media: {
      DEFAULT_MEDIA_RECEIVER_APP_ID: "CC1AD845",
      StreamType: { BUFFERED: "BUFFERED" },
      MetadataType: { MUSIC_TRACK: 3 },
      ResumeState: { PLAYBACK_START: "PLAYBACK_START" },
      PlayerState,
      IdleReason,
      MediaInfo,
      MusicTrackMediaMetadata: Empty,
      LoadRequest,
      PlayRequest: Empty,
      PauseRequest: Empty,
      StopRequest: Empty,
      SeekRequest: Empty,
    },
  };
  window.cast = {
    framework: {
      CastState,
      SessionState,
      CastContextEventType: {
        CAST_STATE_CHANGED: "CAST_STATE_CHANGED",
        SESSION_STATE_CHANGED: "SESSION_STATE_CHANGED",
      },
      CastContext: { getInstance() { return context; } },
    },
  };

  window.__fakeCast = {
    songId() { return session?.media?.media?.customData?.songId ?? null; },
    playerState() { return session?.media?.playerState ?? "NONE"; },
    positionSeconds() { return session?.media?.getEstimatedTime() ?? 0; },
    finish() { session?.media?.setState(PlayerState.IDLE, IdleReason.FINISHED); },
  };

  window.__onGCastApiAvailable?.(true);
})();
`;

async function installFakeCastSdk(page: Page): Promise<void> {
  await page.route("**/cast_sender.js**", (route) =>
    route.fulfill({
      contentType: "application/javascript",
      body: FAKE_CAST_SDK,
    }),
  );
}

interface HistoryEntry {
  kind: "scrobble" | "session";
  song: { id: string };
  durationSeconds: number | null;
  skipped: boolean | null;
}

async function historyEntries(
  page: Page,
  server: ServerInfo,
): Promise<HistoryEntry[]> {
  const response = await page.request.get(
    `${server.url}/api/history/entries?limit=100`,
    {
      headers: {
        Authorization: `Basic ${Buffer.from(`${server.username}:${server.password}`).toString("base64")}`,
      },
    },
  );
  expect(response.ok()).toBeTruthy();
  const body = (await response.json()) as { items: HistoryEntry[] };
  return body.items;
}

/** Waits until the receiver has played [seconds] of its current song. */
async function receiverPlays(page: Page, seconds: number): Promise<string> {
  await expect
    .poll(() => page.evaluate(() => window.__fakeCast.playerState()), {
      timeout: 15000,
    })
    .toBe("PLAYING");
  await expect
    .poll(() => page.evaluate(() => window.__fakeCast.positionSeconds()), {
      timeout: seconds * 1000 + 10000,
    })
    .toBeGreaterThanOrEqual(seconds);
  const songId = await page.evaluate(() => window.__fakeCast.songId());
  expect(songId).toBeTruthy();
  return songId!;
}

test.describe("Cast listening history", () => {
  test.beforeEach(async ({ authenticatedPage: page, server }) => {
    await resetState(page, server);
    await installFakeCastSdk(page);
    await page.reload();
  });

  test("plays on the receiver are recorded with listening time, scrobbles and skips", async ({
    authenticatedPage: page,
    server,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    await page.getByRole("button", { name: "Cast", exact: true }).click();

    // The receiver plays the first song until it finishes by itself.
    const firstSongId = await receiverPlays(page, 7);
    await page.evaluate(() => window.__fakeCast.finish());
    await expect
      .poll(() => page.evaluate(() => window.__fakeCast.songId()), {
        timeout: 15000,
      })
      .not.toBe(firstSongId);

    await expect
      .poll(
        async () =>
          (await historyEntries(page, server))
            .filter((entry) => entry.song.id === firstSongId)
            .map((entry) => ({
              kind: entry.kind,
              listened:
                entry.durationSeconds !== null &&
                entry.durationSeconds >= 6 &&
                entry.durationSeconds <= 12,
              skipped: entry.skipped ?? false,
            })),
        { timeout: 15000 },
      )
      .toEqual(
        expect.arrayContaining([
          { kind: "session", listened: true, skipped: false },
          { kind: "scrobble", listened: false, skipped: false },
        ]),
      );

    // The second song is skipped from the player bar.
    const secondSongId = await receiverPlays(page, 6);
    await page
      .getByTestId("player-bar")
      .getByRole("button", { name: "Next" })
      .first()
      .click();
    await expect
      .poll(() => page.evaluate(() => window.__fakeCast.songId()), {
        timeout: 15000,
      })
      .not.toBe(secondSongId);

    await expect
      .poll(
        async () =>
          (await historyEntries(page, server)).find(
            (entry) =>
              entry.kind === "session" && entry.song.id === secondSongId,
          )?.skipped,
        { timeout: 15000 },
      )
      .toBe(true);

    // Pausing the receiver reports the third song's time so far.
    const thirdSongId = await receiverPlays(page, 6);
    await pausePlayback(page);
    await expect
      .poll(() => page.evaluate(() => window.__fakeCast.playerState()), {
        timeout: 15000,
      })
      .toBe("PAUSED");
    await expect
      .poll(
        async () =>
          (await historyEntries(page, server)).find(
            (entry) =>
              entry.kind === "session" && entry.song.id === thirdSongId,
          )?.durationSeconds ?? 0,
        { timeout: 15000 },
      )
      .toBeGreaterThanOrEqual(5);
  });
});
