/**
 * Multi-session tests — two browser windows controlling the same session.
 *
 * Tests verify:
 * - Owner tab plays audio, follower tab shows the same track
 * - Toggle shuffle / repeat from either tab does NOT restart playback
 * - Volume change in follower tab is reflected on owner tab
 * - Session switching basics
 */

import { expect, Page, BrowserContext, Locator } from "@playwright/test";
import {
  test,
  waitForPlayerReady,
  resetState,
  ServerInfo,
  loginForSession,
} from "./fixtures";
import {
  gotoAppPath,
  pausePlayback,
  seedSavedAccountsForNextLoad,
  setStoredConnection,
  waitForAuthenticatedHome,
  type StoredConnection,
} from "./app-helpers";
import { setDocumentVisibility } from "./page-visibility";

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

interface MockNativePlaybackState {
  status: "Idle" | "Buffering" | "Playing" | "Paused" | "Ended" | "Error";
  positionMs: number;
  durationMs: number;
  volume: number;
  muted: boolean;
  queueIndex: number;
  queueLength: number;
}

async function installMockTauriBridge(
  page: Page,
  playbackState: MockNativePlaybackState,
): Promise<void> {
  await page.addInitScript((initialPlaybackState) => {
    let nextCallbackId = 1;
    const callbacks = new Map<number, (...args: unknown[]) => unknown>();

    Object.defineProperty(navigator, "maxTouchPoints", {
      configurable: true,
      get: () => 1,
    });
    Object.defineProperty(window, "ontouchstart", {
      configurable: true,
      value: null,
    });

    // Minimal Tauri bridge for browser-level Android lifecycle coverage.
    // Mutation commands are no-ops; reads return representative shapes.
    Object.assign(window, {
      __FERROTUNE_NATIVE_AUDIO__: true,
      __TAURI_INTERNALS__: {
        invoke: async (command: string) => {
          if (command.endsWith("|get_state")) return initialPlaybackState;
          if (command.endsWith("|get_safe_area_insets")) {
            return { top: 0, bottom: 0 };
          }
          if (command.endsWith("|get_downloads")) return { downloads: [] };
          if (command.endsWith("|get_cast_state")) {
            return { available: false, connected: false };
          }
          if (command.endsWith("|get_cast_media_status")) return null;
          return null;
        },
        transformCallback: (
          callback: (...args: unknown[]) => unknown,
        ): number => {
          const id = nextCallbackId++;
          callbacks.set(id, callback);
          return id;
        },
        unregisterCallback: (id: number) => callbacks.delete(id),
        convertFileSrc: (path: string) => path,
      },
    });
  }, playbackState);
}

/**
 * Create a second authenticated browser context + page pointing at the same
 * Ferrotune server.  Returns the fully-logged-in page.
 */
async function createSecondTab(
  browser: import("@playwright/test").Browser,
  server: ServerInfo,
  baseURL: string,
  preparePage?: (page: Page) => Promise<void>,
): Promise<{ context: BrowserContext; page: Page }> {
  const context = await browser.newContext({
    baseURL,
    viewport: { width: 1440, height: 900 },
  });
  const page = await context.newPage();
  await preparePage?.(page);

  const login = await loginForSession(server.url, {
    username: server.username,
    password: server.password,
  });
  const connection: StoredConnection = {
    serverUrl: server.url,
    username: login.user.username,
    userId: login.user.id,
    email: login.user.email ?? null,
    isAdmin: login.user.isAdmin,
    sessionToken: login.sessionToken,
    sessionExpiresAt: login.sessionExpiresAt,
    urlToken: login.urlToken,
    urlTokenExpiresAt: login.urlTokenExpiresAt,
  };

  // Navigate and inject auth (both connection and saved accounts for dropdown)
  await page.goto("/");
  await setStoredConnection(page, connection);
  await page.evaluate((conn) => {
    localStorage.setItem("ferrotune-saved-accounts", JSON.stringify([conn]));
  }, connection);
  await gotoAppPath(page, "/");
  await waitForAuthenticatedHome(page);
  return { context, page };
}

/**
 * Get the playback progress (current time in seconds) shown in the player bar.
 * Returns 0 if not found.
 */
async function getDisplayedCurrentTime(page: Page): Promise<number> {
  const timeText = await page
    .locator('[data-testid="player-bar"]')
    .getByTestId("progress-current-duration")
    .first()
    .textContent();
  if (!timeText) return 0;

  return parseDurationText(timeText.split("/")[0] ?? "");
}

function parseDurationText(value: string): number {
  const parts = value.trim().split(":").map(Number);
  if (parts.some((part) => !Number.isFinite(part))) return 0;

  if (parts.length === 2) return parts[0] * 60 + parts[1];
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  return 0;
}

async function sendTakeoverCommand(
  page: Page,
  options?: { resumePlayback?: boolean; positionMs?: number },
): Promise<void> {
  await page.evaluate(async ({ resumePlayback, positionMs }) => {
    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );
    const sessionId = JSON.parse(
      sessionStorage.getItem("ferrotune-session-id") || "null",
    );
    const clientId = JSON.parse(
      sessionStorage.getItem("ferrotune-client-id") || "null",
    );

    if (!connection?.serverUrl || !connection.sessionToken) {
      throw new Error("Missing authenticated connection in localStorage");
    }

    if (!sessionId || !clientId) {
      throw new Error("Missing session or client id in sessionStorage");
    }

    const response = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions/${encodeURIComponent(sessionId)}/command`,
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${connection.sessionToken}`,
        },
        body: JSON.stringify({
          action: "takeOver",
          clientId,
          clientName: "ferrotune-web",
          ...(resumePlayback !== undefined ? { resumePlayback } : {}),
          ...(positionMs !== undefined ? { positionMs } : {}),
        }),
      },
    );

    if (!response.ok) {
      throw new Error(`Takeover command failed: ${response.status}`);
    }
  }, options ?? {});
}

/**
 * Send a heartbeat as this page's client. It goes through `page.request`, so
 * `page.route()` handlers that silence the app's own heartbeats don't apply.
 */
async function sendSessionHeartbeat(
  page: Page,
  options: { isPlaying: boolean; currentIndex?: number; positionMs?: number },
): Promise<void> {
  const { serverUrl, sessionToken, sessionId, clientId } = await page.evaluate(
    () => {
      const connection = JSON.parse(
        localStorage.getItem("ferrotune-connection") || "null",
      );
      return {
        serverUrl: (connection?.serverUrl ?? null) as string | null,
        sessionToken: (connection?.sessionToken ?? null) as string | null,
        sessionId: JSON.parse(
          sessionStorage.getItem("ferrotune-session-id") || "null",
        ) as string | null,
        clientId: JSON.parse(
          sessionStorage.getItem("ferrotune-client-id") || "null",
        ) as string | null,
      };
    },
  );

  if (!serverUrl || !sessionToken) {
    throw new Error("Missing authenticated connection in localStorage");
  }
  if (!sessionId || !clientId) {
    throw new Error("Missing session or client id in sessionStorage");
  }

  const response = await page.request.post(
    `${serverUrl.replace(/\/$/, "")}/api/sessions/${encodeURIComponent(sessionId)}/heartbeat`,
    {
      headers: { Authorization: `Bearer ${sessionToken}` },
      data: {
        clientId,
        isPlaying: options.isPlaying,
        currentIndex: options.currentIndex ?? 0,
        positionMs: options.positionMs ?? 0,
      },
    },
  );
  if (!response.ok()) {
    throw new Error(`Heartbeat failed: ${response.status()}`);
  }
}

async function getStoredAudioOwnership(page: Page): Promise<boolean> {
  return page.evaluate(() =>
    JSON.parse(sessionStorage.getItem("ferrotune-is-audio-owner") || "true"),
  );
}

async function getStoredClientId(page: Page): Promise<string | null> {
  return page.evaluate(() =>
    JSON.parse(sessionStorage.getItem("ferrotune-client-id") || "null"),
  );
}

async function getConnectedClientCount(page: Page): Promise<number> {
  return page.evaluate(async () => {
    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );

    if (!connection?.serverUrl || !connection.sessionToken) {
      return 0;
    }

    const response = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions/clients`,
      {
        headers: {
          Authorization: `Bearer ${connection.sessionToken}`,
        },
      },
    );
    if (!response.ok) return 0;

    const data: { clients: Array<{ clientId: string }> } =
      await response.json();
    return data.clients.length;
  });
}

interface ConnectedClientSnapshot {
  clientId: string;
  clientName: string;
  displayName: string;
  networkAddress?: string | null;
  hostname?: string | null;
  networkLabel?: string | null;
  deviceLabel?: string | null;
  isOwner: boolean;
}

async function getConnectedClients(
  page: Page,
): Promise<ConnectedClientSnapshot[]> {
  return page.evaluate(async () => {
    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );

    if (!connection?.serverUrl || !connection.sessionToken) {
      return [];
    }

    const response = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions/clients`,
      {
        headers: {
          Authorization: `Bearer ${connection.sessionToken}`,
        },
      },
    );
    if (!response.ok) return [];

    const data: { clients: ConnectedClientSnapshot[] } = await response.json();
    return data.clients;
  });
}

async function getCurrentQueuePositionMs(page: Page): Promise<number | null> {
  return page.evaluate(async () => {
    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );
    const sessionId = JSON.parse(
      sessionStorage.getItem("ferrotune-session-id") || "null",
    );

    if (!connection?.serverUrl || !connection.sessionToken || !sessionId) {
      return null;
    }

    const url = new URL(
      `${connection.serverUrl.replace(/\/$/, "")}/api/queue/current-window`,
    );
    url.searchParams.set("radius", "20");
    url.searchParams.set("sessionId", sessionId);

    const response = await fetch(url.toString(), {
      headers: {
        Authorization: `Bearer ${connection.sessionToken}`,
      },
    });
    if (!response.ok) return null;

    const data: { positionMs: number } = await response.json();
    return data.positionMs;
  });
}

async function connectSyntheticSessionClient(
  page: Page,
  options: { clientId: string; clientName: string; deviceLabel?: string },
): Promise<void> {
  await page.evaluate(async ({ clientId, clientName, deviceLabel }) => {
    type SyntheticSessionWindow = typeof window & {
      __ferrotuneSyntheticSessionClients?: EventSource[];
    };

    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );
    if (
      !connection?.serverUrl ||
      !connection.sessionToken ||
      !connection.urlToken
    ) {
      throw new Error("Missing authenticated session for synthetic client");
    }

    const authHeader = `Bearer ${connection.sessionToken}`;
    const sessionResponse = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions`,
      { headers: { Authorization: authHeader } },
    );
    if (!sessionResponse.ok) {
      throw new Error(`Session lookup failed: ${sessionResponse.status}`);
    }
    const session: { id: string } = await sessionResponse.json();

    const params = new URLSearchParams({
      urlToken: connection.urlToken,
      v: "1.16.1",
      c: "ferrotune-web",
      clientId,
      clientName,
    });
    if (deviceLabel) params.set("deviceLabel", deviceLabel);
    const url = `${connection.serverUrl.replace(/\/$/, "")}/api/sessions/${encodeURIComponent(session.id)}/events?${params.toString()}`;

    await new Promise<void>((resolve, reject) => {
      const eventSource = new EventSource(url);
      const syntheticWindow = window as SyntheticSessionWindow;
      syntheticWindow.__ferrotuneSyntheticSessionClients ??= [];
      syntheticWindow.__ferrotuneSyntheticSessionClients.push(eventSource);

      eventSource.onopen = () => resolve();
      eventSource.onerror = () => reject(new Error("Synthetic SSE failed"));
    });
  }, options);
}

async function closeSyntheticSessionClients(page: Page): Promise<void> {
  await page.evaluate(() => {
    type SyntheticSessionWindow = typeof window & {
      __ferrotuneSyntheticSessionClients?: EventSource[];
    };

    const syntheticWindow = window as SyntheticSessionWindow;
    for (const eventSource of syntheticWindow.__ferrotuneSyntheticSessionClients ??
      []) {
      eventSource.close();
    }
    syntheticWindow.__ferrotuneSyntheticSessionClients = [];
  });
}

async function sendTakeoverCommandForClient(
  page: Page,
  options: { clientId: string; clientName: string; positionMs?: number },
): Promise<void> {
  await page.evaluate(async ({ clientId, clientName, positionMs }) => {
    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );
    if (!connection?.serverUrl || !connection.sessionToken) {
      throw new Error("Missing authenticated session for takeover command");
    }

    const authHeader = `Bearer ${connection.sessionToken}`;
    const sessionResponse = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions`,
      { headers: { Authorization: authHeader } },
    );
    if (!sessionResponse.ok) {
      throw new Error(`Session lookup failed: ${sessionResponse.status}`);
    }
    const session: { id: string } = await sessionResponse.json();

    const response = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions/${encodeURIComponent(session.id)}/command`,
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: authHeader,
        },
        body: JSON.stringify({
          action: "takeOver",
          clientId,
          clientName,
          resumePlayback: true,
          ...(positionMs !== undefined ? { positionMs } : {}),
        }),
      },
    );

    if (!response.ok) {
      throw new Error(`Takeover command failed: ${response.status}`);
    }
  }, options);
}

async function getStoredSessionCloneValues(
  page: Page,
): Promise<Record<string, string>> {
  return page.evaluate(() => {
    const keys = [
      "ferrotune-client-id",
      "ferrotune-client-tab-instance-id",
      "ferrotune-session-id",
      "ferrotune-session-account-key",
      "ferrotune-is-audio-owner",
    ];
    return Object.fromEntries(
      keys.flatMap((key) => {
        const value = sessionStorage.getItem(key);
        return value === null ? [] : [[key, value]];
      }),
    );
  });
}

async function expectConnectedWebClientsInMenu(
  page: Page,
  count: number,
): Promise<void> {
  await page
    .getByRole("button", { name: /profile|@/i })
    .first()
    .click();
  await expect(page.getByText("Connected Clients")).toBeVisible({
    timeout: 10000,
  });
  await expect(
    page.locator('[role="menuitem"]').filter({ hasText: /Web/ }),
  ).toHaveCount(count, { timeout: 10000 });
  await page.keyboard.press("Escape");
}

async function expectWaveformCanvasPainted(page: Page): Promise<void> {
  const canvas = page.getByTestId("player-bar").locator("canvas").first();
  await expect(canvas).toBeVisible({ timeout: 10000 });
  await expect
    .poll(async () => {
      return canvas.evaluate((element) => {
        if (!(element instanceof HTMLCanvasElement)) return false;
        const waveformCanvas = element;
        const context = waveformCanvas.getContext("2d");
        if (
          !context ||
          waveformCanvas.width === 0 ||
          waveformCanvas.height === 0
        ) {
          return false;
        }

        const data = context.getImageData(
          0,
          0,
          waveformCanvas.width,
          waveformCanvas.height,
        ).data;
        for (let index = 3; index < data.length; index += 4) {
          if (data[index] !== 0) return true;
        }
        return false;
      });
    })
    .toBe(true);
}

async function getThisClientServerOwnership(page: Page): Promise<boolean> {
  return page.evaluate(async () => {
    const connection = JSON.parse(
      localStorage.getItem("ferrotune-connection") || "null",
    );
    const clientId = JSON.parse(
      sessionStorage.getItem("ferrotune-client-id") || "null",
    );

    if (!connection?.serverUrl || !connection.sessionToken || !clientId) {
      return false;
    }

    const response = await fetch(
      `${connection.serverUrl.replace(/\/$/, "")}/api/sessions/clients`,
      {
        headers: {
          Authorization: `Bearer ${connection.sessionToken}`,
        },
      },
    );
    if (!response.ok) return false;

    const data: {
      clients: Array<{ clientId: string; isOwner: boolean }>;
    } = await response.json();
    return data.clients.some(
      (client) => client.clientId === clientId && client.isOwner,
    );
  });
}

async function allAudioElementsPaused(page: Page): Promise<boolean> {
  return page.evaluate(() =>
    Array.from(document.querySelectorAll("audio")).every(
      (audio) => audio.paused,
    ),
  );
}

interface BrowserAudioPlaybackSnapshot {
  isPlaying: boolean;
  maxCurrentTime: number;
}

async function getBrowserAudioPlaybackSnapshot(
  page: Page,
): Promise<BrowserAudioPlaybackSnapshot> {
  return page.evaluate(() => {
    const audioElements = Array.from(document.querySelectorAll("audio"));

    return {
      isPlaying: audioElements.some((audio) => !audio.paused && !audio.ended),
      maxCurrentTime: audioElements.reduce(
        (maxTime, audio) => Math.max(maxTime, audio.currentTime),
        0,
      ),
    };
  });
}

async function installAudioPauseProbe(page: Page): Promise<void> {
  await page.addInitScript(() => {
    interface AudioPauseProbeEvent {
      at: number;
      currentTime: number;
      readyState: number;
      wasPaused: boolean;
    }

    type ProbeWindow = typeof window & {
      __ferrotuneAudioPauseEvents?: AudioPauseProbeEvent[];
      __ferrotuneAudioPauseProbeInstalled?: boolean;
    };

    const probeWindow = window as ProbeWindow;
    if (probeWindow.__ferrotuneAudioPauseProbeInstalled) return;

    probeWindow.__ferrotuneAudioPauseEvents = [];
    probeWindow.__ferrotuneAudioPauseProbeInstalled = true;

    const originalPause = HTMLMediaElement.prototype.pause;
    HTMLMediaElement.prototype.pause = function patchedPause(
      this: HTMLMediaElement,
    ) {
      probeWindow.__ferrotuneAudioPauseEvents?.push({
        at: performance.now(),
        currentTime: this.currentTime,
        readyState: this.readyState,
        wasPaused: this.paused,
      });
      return originalPause.call(this);
    };
  });
}

async function resetAudioPauseProbe(page: Page): Promise<void> {
  await page.evaluate(() => {
    type ProbeWindow = typeof window & {
      __ferrotuneAudioPauseEvents?: number[];
    };

    (window as ProbeWindow).__ferrotuneAudioPauseEvents = [];
  });
}

async function getAudioPauseProbeCount(page: Page): Promise<number> {
  return page.evaluate(() => {
    interface AudioPauseProbeEvent {
      currentTime: number;
      wasPaused: boolean;
    }

    type ProbeWindow = typeof window & {
      __ferrotuneAudioPauseEvents?: AudioPauseProbeEvent[];
    };

    return (
      (window as ProbeWindow).__ferrotuneAudioPauseEvents?.filter(
        (event) => !event.wasPaused && event.currentTime > 0.5,
      ).length ?? 0
    );
  });
}

async function playFirstAlbumSong(page: Page): Promise<void> {
  await gotoAppPath(page, "/library");
  await page.waitForLoadState("domcontentloaded");

  const testAlbum = page
    .locator("a")
    .filter({ hasText: /^Test Album/ })
    .first();
  await expect(testAlbum).toBeVisible({ timeout: 10000 });
  await testAlbum.click();

  await page.waitForURL(/\/library\/albums\//, { timeout: 10000 });
  const firstTrack = page.locator('[data-testid="song-row"]').first();
  await expect(firstTrack).toBeVisible({ timeout: 10000 });
  await firstTrack
    .getByRole("button", { name: /^Play$/ })
    .first()
    .click();
}

async function playAlbumTrackAndPause(
  page: Page,
  albumName: string,
  trackName: string,
): Promise<void> {
  await gotoAppPath(page, "/library");
  await page.waitForLoadState("domcontentloaded");

  const album = page
    .locator("a")
    .filter({ hasText: new RegExp(`^${albumName}`) })
    .first();
  await expect(album).toBeVisible({ timeout: 10000 });
  await album.click();

  await page.waitForURL(/\/library\/albums\//, { timeout: 10000 });
  const track = page
    .locator('[data-testid="song-row"]')
    .filter({ hasText: trackName })
    .first();
  await expect(track).toBeVisible({ timeout: 10000 });
  await track
    .getByRole("button", { name: /^Play$/ })
    .first()
    .click();

  await waitForPlayerReady(page);
  await expect(page.getByTestId("player-bar")).toContainText(trackName, {
    timeout: 10000,
  });
  await pauseCurrentPlayback(page);
}

async function pauseCurrentPlayback(page: Page): Promise<void> {
  const playerBar = page.getByTestId("player-bar");
  const pauseBtn = playerBar.getByRole("button", { name: "Pause" }).first();

  // Slow CI runners can take far longer than the 10s default for the player
  // to settle into its playing state; the app is playing in the screenshots
  // even when the probe times out. Waiting for Pause also asserts playback
  // started before the pause is exercised.
  await expect(pauseBtn).toBeVisible({ timeout: 30000 });
  await pausePlayback(page);
}

async function waitForFullscreenPlayerSettled(
  fullscreenPlayer: Locator,
): Promise<void> {
  const closeButton = fullscreenPlayer.getByRole("button", {
    name: /close fullscreen player/i,
  });

  await expect(closeButton).toBeVisible({ timeout: 10000 });
  await expect
    .poll(
      async () => {
        const box = await fullscreenPlayer.boundingBox();
        return Math.abs(box?.y ?? Number.POSITIVE_INFINITY);
      },
      { timeout: 10000 },
    )
    .toBeLessThan(8);
}

async function playFirstSongAndPause(page: Page): Promise<void> {
  await playFirstAlbumSong(page);
  await waitForPlayerReady(page);
  await expect(page.getByTestId("player-bar")).toContainText(/Song/, {
    timeout: 10000,
  });
  await pauseCurrentPlayback(page);
}

async function createSecondaryUser(
  page: Page,
  server: ServerInfo,
): Promise<{ username: string; password: string; label: string }> {
  const username = `secondary${Date.now()}`;
  const password = "secondarypass";
  const response = await page.request.post(`${server.url}/api/users`, {
    headers: {
      Authorization: `Basic ${Buffer.from(`${server.username}:${server.password}`).toString("base64")}`,
    },
    data: {
      username,
      password,
      email: null,
      isAdmin: false,
      libraryAccess: [],
    },
  });

  if (!response.ok()) {
    throw new Error(
      `Failed to create secondary user: ${response.status()} ${await response.text()}`,
    );
  }

  return { username, password, label: "Secondary account" };
}

async function addSecondarySavedAccount(
  page: Page,
  server: ServerInfo,
  secondary: { username: string; password: string; label: string },
): Promise<void> {
  const secondaryLogin = await loginForSession(server.url, secondary);
  const secondaryConnection: StoredConnection = {
    serverUrl: server.url,
    username: secondaryLogin.user.username,
    userId: secondaryLogin.user.id,
    email: secondaryLogin.user.email ?? null,
    isAdmin: secondaryLogin.user.isAdmin,
    sessionToken: secondaryLogin.sessionToken,
    sessionExpiresAt: secondaryLogin.sessionExpiresAt,
    urlToken: secondaryLogin.urlToken,
    urlTokenExpiresAt: secondaryLogin.urlTokenExpiresAt,
  };

  await seedSavedAccountsForNextLoad(page, () => [
    { ...secondaryConnection, label: secondary.label },
  ]);
  await page.reload();
}

async function switchToSavedAccount(
  page: Page,
  currentButtonName: RegExp,
  targetMenuItemName: string | RegExp,
  expectedUsername: string,
): Promise<void> {
  await page.getByRole("button", { name: currentButtonName }).click();
  await page.getByRole("menuitem", { name: targetMenuItemName }).click();

  await expect
    .poll(() =>
      page.evaluate(() => {
        const connection = JSON.parse(
          localStorage.getItem("ferrotune-connection") || "null",
        );
        return connection?.username ?? "";
      }),
    )
    .toBe(expectedUsername);
  await waitForAuthenticatedHome(page);
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

test.describe.serial("Multi-Session Playback", () => {
  test.beforeEach(async ({ authenticatedPage: page, server }) => {
    await resetState(page, server);
    // Ensure saved accounts are set so the session dropdown renders
    await seedSavedAccountsForNextLoad(page);
    await page.reload();
  });

  test("refresh keeps this web tab marked as session owner", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSongAndPause(page);
    const clientIdBeforeReload = await getStoredClientId(page);
    expect(clientIdBeforeReload).not.toBeNull();

    await expect
      .poll(() => getThisClientServerOwnership(page), { timeout: 10000 })
      .toBe(true);

    await page.reload();
    await waitForAuthenticatedHome(page);

    await expect.poll(() => getStoredClientId(page)).toBe(clientIdBeforeReload);
    await expect
      .poll(() => getThisClientServerOwnership(page), { timeout: 10000 })
      .toBe(true);
  });

  test("mobile WebView recreation keeps one device client identity", async ({
    authenticatedPage: page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await installMockTauriBridge(page, {
      status: "Idle",
      positionMs: 0,
      durationMs: 0,
      volume: 1,
      muted: false,
      queueIndex: -1,
      queueLength: 0,
    });

    await page.evaluate(() => {
      localStorage.removeItem("ferrotune-mobile-client-id");
      sessionStorage.removeItem("ferrotune-client-id");
      sessionStorage.removeItem("ferrotune-client-tab-instance-id");
    });

    await page.reload();
    await waitForAuthenticatedHome(page);

    await expect
      .poll(() =>
        page.evaluate(() =>
          JSON.parse(
            localStorage.getItem("ferrotune-mobile-client-id") || "null",
          ),
        ),
      )
      .not.toBeNull();
    const firstMobileClientId = await page.evaluate(() =>
      JSON.parse(localStorage.getItem("ferrotune-mobile-client-id") || "null"),
    );

    // Simulate Android discarding and recreating the WebView. sessionStorage
    // is gone, while application localStorage survives.
    await page.evaluate(() => {
      sessionStorage.removeItem("ferrotune-client-id");
      sessionStorage.removeItem("ferrotune-client-tab-instance-id");
    });
    await page.reload();
    await waitForAuthenticatedHome(page);

    const durableClientId = await page.evaluate(() =>
      JSON.parse(localStorage.getItem("ferrotune-mobile-client-id") || "null"),
    );
    const sessionClientId = await getStoredClientId(page);
    expect(durableClientId).toBe(firstMobileClientId);
    expect(sessionClientId).toBe(firstMobileClientId);
  });

  test("initial native track event preserves restored paused progress", async ({
    authenticatedPage: page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await playFirstSongAndPause(page);
    await installMockTauriBridge(page, {
      status: "Paused",
      positionMs: 0,
      durationMs: 3_000,
      volume: 1,
      muted: false,
      queueIndex: 0,
      queueLength: 3,
    });

    await page.reload({ waitUntil: "domcontentloaded" });
    await waitForAuthenticatedHome(page);

    const playerBar = page.getByTestId("player-bar");
    await expect(playerBar).toContainText("First Song", { timeout: 10000 });
    const progress = playerBar.getByRole("slider", {
      name: "Playback progress",
    });
    await expect
      .poll(() =>
        page.evaluate(
          () =>
            typeof (
              window as typeof window & { __ferrotuneNativeAudio?: unknown }
            ).__ferrotuneNativeAudio === "function",
        ),
      )
      .toBe(true);
    await page.evaluate(() => {
      type NativeCallbackWindow = typeof window & {
        __ferrotuneNativeAudio?: (
          event: string,
          data: Record<string, unknown>,
        ) => void;
      };
      const callback = (window as NativeCallbackWindow).__ferrotuneNativeAudio;
      if (!callback)
        throw new Error("Native audio callback was not registered");
      callback("progress", {
        positionMs: 1_800,
        durationMs: 3_000,
        bufferedMs: 0,
      });
      callback("state-change", { state: { status: "Paused" } });
    });
    await expect
      .poll(async () => Number(await progress.getAttribute("aria-valuenow")))
      .toBeGreaterThan(40);

    await page.evaluate(() => {
      type NativeCallbackWindow = typeof window & {
        __ferrotuneNativeAudio?: (
          event: string,
          data: Record<string, unknown>,
        ) => void;
      };
      (window as NativeCallbackWindow).__ferrotuneNativeAudio?.(
        "track-change",
        { queueIndex: 0 },
      );
    });
    await page.evaluate(
      () =>
        new Promise<void>((resolve) =>
          requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
        ),
    );

    expect(
      Number(await progress.getAttribute("aria-valuenow")),
    ).toBeGreaterThan(40);
  });

  test("new tab cloned from an owner gets its own client and updates both session lists", async ({
    authenticatedPage: ownerPage,
  }) => {
    await playFirstSongAndPause(ownerPage);
    const ownerClientId = await getStoredClientId(ownerPage);
    expect(ownerClientId).not.toBeNull();

    const clonedSessionValues = await getStoredSessionCloneValues(ownerPage);
    const ownerTabInstanceId = JSON.parse(
      clonedSessionValues["ferrotune-client-tab-instance-id"] ?? "null",
    );
    expect(ownerTabInstanceId).not.toBeNull();

    await expect
      .poll(() =>
        ownerPage.evaluate((tabInstanceId) => {
          return (
            localStorage.getItem(
              `ferrotune-active-client-tab:${tabInstanceId}`,
            ) !== null
          );
        }, ownerTabInstanceId),
      )
      .toBe(true);

    const clonePage = await ownerPage.context().newPage();
    await clonePage.addInitScript((values) => {
      for (const [key, value] of Object.entries(values)) {
        sessionStorage.setItem(key, value);
      }
    }, clonedSessionValues);

    try {
      await clonePage.goto(ownerPage.url());
      await waitForAuthenticatedHome(clonePage);

      const cloneClientId = await getStoredClientId(clonePage);
      expect(cloneClientId).not.toBeNull();
      expect(cloneClientId).not.toBe(ownerClientId);

      await expect
        .poll(() => getConnectedClientCount(ownerPage), { timeout: 10000 })
        .toBe(2);
      await expect
        .poll(() => getConnectedClientCount(clonePage), { timeout: 10000 })
        .toBe(2);

      await expectConnectedWebClientsInMenu(ownerPage, 2);
      await expectConnectedWebClientsInMenu(clonePage, 2);
    } finally {
      await clonePage.close();
    }
  });

  test("closing a tab removes it from the connected-clients list immediately", async ({
    authenticatedPage: ownerPage,
  }) => {
    await playFirstSongAndPause(ownerPage);

    const clonePage = await ownerPage.context().newPage();
    await clonePage.goto(ownerPage.url());
    await waitForAuthenticatedHome(clonePage);

    try {
      await expect
        .poll(() => getConnectedClientCount(ownerPage), { timeout: 10000 })
        .toBe(2);

      // Closing the cloned tab fires a sendBeacon disconnect request.
      // The owner's connected-clients list must drop to 1 almost immediately,
      // without waiting for the ~90s heartbeat grace period.
      await clonePage.close();

      await expect
        .poll(() => getConnectedClientCount(ownerPage), { timeout: 15000 })
        .toBe(1);
    } finally {
      await clonePage.close();
    }
  });

  test("Chromecast session client is listed and can become owner", async ({
    authenticatedPage: page,
  }) => {
    const castClient = {
      clientId: "ferrotune-cast:e2e",
      clientName: "ferrotune-cast",
      deviceLabel: "Living Room TV",
    };

    try {
      await waitForAuthenticatedHome(page);
      await connectSyntheticSessionClient(page, castClient);

      await expect
        .poll(() => getConnectedClients(page), { timeout: 10000 })
        .toContainEqual(
          expect.objectContaining({
            clientId: castClient.clientId,
            clientName: castClient.clientName,
            displayName: "Chromecast",
            deviceLabel: castClient.deviceLabel,
          }),
        );

      await page
        .getByRole("button", { name: /profile|@/i })
        .first()
        .click();
      await expect(page.getByText("Connected Clients")).toBeVisible({
        timeout: 10000,
      });
      await expect(
        page.locator('[role="menuitem"]').filter({ hasText: "Chromecast" }),
      ).toBeVisible({ timeout: 10000 });
      await expect(page.getByText(castClient.deviceLabel)).toBeVisible({
        timeout: 10000,
      });
      await page.keyboard.press("Escape");

      await sendTakeoverCommandForClient(page, castClient);

      await expect
        .poll(
          async () => {
            const clients = await getConnectedClients(page);
            return clients.some(
              (client) =>
                client.clientId === castClient.clientId && client.isOwner,
            );
          },
          { timeout: 10000 },
        )
        .toBe(true);
    } finally {
      await closeSyntheticSessionClients(page);
    }
  });

  test("a tab never plays or advances while another client owns the session", async ({
    authenticatedPage: page,
  }) => {
    // A background tab restored after a reload must stay silent while a
    // Chromecast plays, and its track ending must not take the session.
    const castClient = {
      clientId: "ferrotune-cast:silent-tab",
      clientName: "ferrotune-cast",
    };
    const takeOvers: unknown[] = [];
    page.on("request", (request) => {
      if (request.method() === "POST" && request.url().endsWith("/command")) {
        const body = request.postDataJSON() as { action?: string };
        if (body?.action === "takeOver") takeOvers.push(body);
      }
    });

    try {
      await playFirstSongAndPause(page);
      await connectSyntheticSessionClient(page, castClient);
      await sendTakeoverCommandForClient(page, castClient);
      await expect(
        page
          .getByTestId("player-bar")
          .getByRole("button", { name: /playing on chromecast/i }),
      ).toBeVisible({ timeout: 10000 });
      takeOvers.length = 0;

      await page.evaluate(() => {
        for (const audio of Array.from(document.querySelectorAll("audio"))) {
          if (audio.src) audio.play().catch(() => {});
        }
      });
      await expect.poll(() => allAudioElementsPaused(page)).toBe(true);

      await page.evaluate(() => {
        for (const audio of Array.from(document.querySelectorAll("audio"))) {
          audio.dispatchEvent(new Event("ended"));
        }
      });
      const clients = await getConnectedClients(page);
      expect(
        clients.find((client) => client.clientId === castClient.clientId)
          ?.isOwner,
      ).toBe(true);
      expect(takeOvers).toEqual([]);
      expect(await allAudioElementsPaused(page)).toBe(true);
    } finally {
      await closeSyntheticSessionClients(page);
    }
  });

  test("player bar session indicator opens connected clients", async ({
    authenticatedPage: page,
  }) => {
    const castClient = {
      clientId: "ferrotune-cast:bar-indicator",
      clientName: "ferrotune-cast",
    };

    try {
      await playFirstSongAndPause(page);
      await connectSyntheticSessionClient(page, castClient);
      await sendTakeoverCommandForClient(page, castClient);

      const playerBar = page.getByTestId("player-bar");
      const sessionButton = playerBar.getByRole("button", {
        name: /playing on chromecast/i,
      });
      await expect(sessionButton).toBeVisible({ timeout: 10000 });
      await sessionButton.click();

      await expect(page.getByText("Connected Clients")).toBeVisible({
        timeout: 10000,
      });
      await expect(
        page.locator('[role="menuitem"]').filter({ hasText: "Chromecast" }),
      ).toBeVisible({ timeout: 10000 });
      await page.keyboard.press("Escape");
    } finally {
      await closeSyntheticSessionClients(page);
    }
  });

  test("fullscreen session indicator opens connected clients", async ({
    authenticatedPage: page,
  }) => {
    const castClient = {
      clientId: "ferrotune-cast:fullscreen-indicator",
      clientName: "ferrotune-cast",
    };

    try {
      await playFirstSongAndPause(page);
      await connectSyntheticSessionClient(page, castClient);
      await sendTakeoverCommandForClient(page, castClient);

      const playerBar = page.getByTestId("player-bar");
      await expect(
        playerBar.getByRole("button", { name: /playing on chromecast/i }),
      ).toBeVisible({ timeout: 10000 });
      await playerBar.getByRole("button", { name: "Fullscreen" }).click();

      const fullscreenPlayer = page.locator('[data-fullscreen-player="true"]');
      await expect(fullscreenPlayer).toBeVisible({ timeout: 10000 });
      await waitForFullscreenPlayerSettled(fullscreenPlayer);
      const sessionButton = fullscreenPlayer.getByRole("button", {
        name: /playing on chromecast/i,
      });
      await expect(sessionButton).toBeVisible({ timeout: 10000 });
      await sessionButton.click();

      await expect(page.getByText("Connected Clients")).toBeVisible({
        timeout: 10000,
      });
      await expect(
        page.locator('[role="menuitem"]').filter({ hasText: "Chromecast" }),
      ).toBeVisible({ timeout: 10000 });
      await page.keyboard.press("Escape");
    } finally {
      await closeSyntheticSessionClients(page);
    }
  });

  test("idle phones are listed and woken when playback moves to them", async ({
    authenticatedPage: page,
  }) => {
    // The test server has no push messaging, so the idle phone a server with
    // FCM would list is added to the real client list.
    const idlePhone = {
      clientId: "e2e-idle-phone",
      clientName: "ferrotune-mobile",
      displayName: "Mobile",
      networkAddress: null,
      hostname: null,
      networkLabel: null,
      deviceLabel: "Pixel E2E",
      isOwner: false,
      isIdle: true,
    };
    await page.route("**/api/sessions/clients", async (route) => {
      try {
        const response = await route.fetch();
        const body = await response.json();
        await route.fulfill({
          response,
          json: { ...body, clients: [...body.clients, idlePhone] },
        });
      } catch {
        // The reload below disposes requests the previous page left in
        // flight; nothing reads their responses.
        await route.abort().catch(() => {});
      }
    });
    await page.reload();
    await waitForAuthenticatedHome(page);

    await page
      .getByRole("button", { name: /profile|@/i })
      .first()
      .click();
    const phoneItem = page
      .locator('[role="menuitem"]')
      .filter({ hasText: idlePhone.deviceLabel });
    await expect(phoneItem).toContainText("Idle", { timeout: 10000 });

    const command = page.waitForRequest(
      (request) =>
        request.method() === "POST" && request.url().endsWith("/command"),
    );
    await phoneItem.click();
    expect((await command).postDataJSON()).toMatchObject({
      action: "takeOver",
      clientId: idlePhone.clientId,
      wakeTarget: true,
    });
  });

  test("follower joining mid-song loads the current waveform", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    await playFirstAlbumSong(ownerPage);
    await waitForPlayerReady(ownerPage);
    await expect(ownerPage.getByTestId("player-bar")).toContainText(/Song/, {
      timeout: 10000,
    });
    await expect
      .poll(() => getDisplayedCurrentTime(ownerPage), { timeout: 10000 })
      .toBeGreaterThan(0);
    // Model the autonomous Android service's authoritative heartbeat. The
    // canonical queue position is deliberately not written by heartbeats, so
    // a newly opened SSE stream must receive this in-memory live snapshot.
    // This web owner keeps heartbeating its own (few seconds long) playback
    // position, which would overwrite the modelled live position. Stop its
    // heartbeats first, so none can land after the modelled one.
    await ownerPage.route("**/api/sessions/*/heartbeat", (route) =>
      route.abort(),
    );
    await sendSessionHeartbeat(ownerPage, {
      isPlaying: true,
      currentIndex: 0,
      positionMs: 42_000,
    });

    const waveformRequests: string[] = [];
    const waveformHeights = Array.from({ length: 128 }, (_, index) =>
      index % 2 === 0 ? 0.85 : 0.25,
    );
    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
      async (page) => {
        await page.route("**/api/songs/*/waveform", async (route) => {
          waveformRequests.push(route.request().url());
          await route.fulfill({
            status: 200,
            contentType: "application/json",
            body: JSON.stringify({ heights: waveformHeights }),
          });
        });
      },
    );

    try {
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });
      await expect
        .poll(() => getDisplayedCurrentTime(followerPage), { timeout: 10000 })
        .toBeGreaterThanOrEqual(42);
      await expect
        .poll(() => waveformRequests.length, { timeout: 10000 })
        .toBeGreaterThan(0);
      await expectWaveformCanvasPainted(followerPage);
    } finally {
      await followerCtx.close();
    }
  });

  test("follower joining a paused owner loads the current waveform", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    await playFirstSongAndPause(ownerPage);

    let waveformRequestCount = 0;
    const waveformHeights = Array.from({ length: 128 }, (_, index) =>
      index % 2 === 0 ? 0.75 : 0.35,
    );
    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
      async (page) => {
        await page.route("**/api/songs/*/waveform", async (route) => {
          waveformRequestCount += 1;
          if (waveformRequestCount === 1) {
            await route.fulfill({
              status: 503,
              contentType: "application/json",
              body: JSON.stringify({ error: "temporary waveform failure" }),
            });
            return;
          }

          await route.fulfill({
            status: 200,
            contentType: "application/json",
            body: JSON.stringify({ heights: waveformHeights }),
          });
        });
      },
    );

    try {
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });
      await expect(
        followerBar.getByRole("button", { name: /^Play$/ }).first(),
      ).toBeVisible({ timeout: 10000 });
      await expect
        .poll(() => waveformRequestCount, { timeout: 10000 })
        .toBeGreaterThan(1);
      await expectWaveformCanvasPainted(followerPage);
    } finally {
      await followerCtx.close();
    }
  });

  test("play after reload keeps browser audio running", async ({
    authenticatedPage: page,
  }) => {
    await installAudioPauseProbe(page);
    await playFirstSongAndPause(page);
    await page.reload({ waitUntil: "domcontentloaded" });

    const playerBar = page.getByTestId("player-bar");
    const playButton = playerBar
      .getByRole("button", { name: /^Play$/ })
      .first();
    await expect(playButton).toBeVisible({ timeout: 10000 });

    await resetAudioPauseProbe(page);
    await playButton.click();

    await expect
      .poll(async () => {
        const snapshot = await getBrowserAudioPlaybackSnapshot(page);
        return snapshot.isPlaying && snapshot.maxCurrentTime > 1.5;
      })
      .toBe(true);

    await expect.poll(() => getAudioPauseProbeCount(page)).toBe(0);
  });

  test("switching accounts restores each user's loaded queue", async ({
    authenticatedPage: page,
    server,
  }) => {
    const secondary = await createSecondaryUser(page, server);
    await addSecondarySavedAccount(page, server, secondary);
    await waitForAuthenticatedHome(page);

    await playAlbumTrackAndPause(page, "Test Album", "First Song");

    await switchToSavedAccount(
      page,
      /testadmin@/i,
      secondary.label,
      secondary.username,
    );
    await playAlbumTrackAndPause(page, "Another Album", "FLAC Track One");

    await switchToSavedAccount(
      page,
      new RegExp(`${secondary.username}@`, "i"),
      /testadmin@/i,
      server.username,
    );
    await expect(page.getByTestId("player-bar")).toContainText("First Song", {
      timeout: 15000,
    });
    await expect(
      page
        .getByTestId("player-bar")
        .getByRole("button", { name: /^Play$/ })
        .first(),
    ).toBeVisible({ timeout: 10000 });

    await switchToSavedAccount(
      page,
      /testadmin@/i,
      secondary.label,
      secondary.username,
    );
    await expect(page.getByTestId("player-bar")).toContainText(
      "FLAC Track One",
      { timeout: 15000 },
    );
  });

  test("queue metadata changes (shuffle, repeat) do not restart playback on owner", async ({
    authenticatedPage: page,
  }) => {
    // Start playback on the owner tab
    await playFirstSongAndPause(page);

    const playerBar = page.getByTestId("player-bar");
    const playBtn = playerBar.getByRole("button", { name: /^Play$/ }).first();
    const pauseBtn = playerBar.getByRole("button", { name: "Pause" }).first();

    // Capture time while paused
    const timeBeforeShuffle = await getDisplayedCurrentTime(page);

    // Toggle shuffle - should NOT restart or affect paused state
    const shuffleBtn = playerBar.getByRole("button", { name: "Shuffle" });
    const shuffleBefore = await shuffleBtn.getAttribute("aria-pressed");
    await shuffleBtn.click();
    await expect(shuffleBtn).not.toHaveAttribute(
      "aria-pressed",
      shuffleBefore ?? "false",
    );

    const timeAfterShuffle = await getDisplayedCurrentTime(page);
    expect(timeAfterShuffle).toBe(timeBeforeShuffle);
    await expect(playBtn).toBeVisible({ timeout: 5000 });

    // Toggle repeat - should also NOT restart or affect paused state
    const repeatBtn = playerBar.getByRole("button", { name: "Repeat" });
    const repeatBefore = await repeatBtn.getAttribute("data-repeat-mode");
    await repeatBtn.click();
    await expect(repeatBtn).not.toHaveAttribute(
      "data-repeat-mode",
      repeatBefore ?? "off",
    );

    const timeAfterRepeat = await getDisplayedCurrentTime(page);
    expect(timeAfterRepeat).toBe(timeBeforeShuffle);
    await expect(playBtn).toBeVisible({ timeout: 5000 });

    // Resume playback — should continue from where it was
    await playBtn.click();
    await expect(pauseBtn).toBeVisible({ timeout: 5000 });
  });

  test("follower can see owner playback state and control play/pause", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    // Start playback on owner and immediately pause to avoid short test songs
    // from finishing before follower is ready
    await playFirstSongAndPause(ownerPage);

    const ownerBar = ownerPage.getByTestId("player-bar");
    const ownerPauseBtn = ownerBar
      .getByRole("button", { name: "Pause" })
      .first();

    // Create a second tab (follower)
    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
    );

    try {
      // Follower auto-joins the owner's session — wait for queue to load
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });

      // Follower should show Play button (since owner is paused)
      const followerPlayBtn = followerBar
        .getByRole("button", { name: /^Play$/ })
        .first();
      await expect(followerPlayBtn).toBeVisible({ timeout: 10000 });

      // Resume from follower
      await followerPlayBtn.click();

      // Owner should resume (show Pause button)
      await expect(ownerPauseBtn).toBeVisible({ timeout: 10000 });

      // Follower should also show Pause now
      const followerPauseBtn = followerBar
        .getByRole("button", { name: "Pause" })
        .first();
      await expect(followerPauseBtn).toBeVisible({ timeout: 10000 });

      // Pause from follower
      await followerPauseBtn.click();

      // Owner should be paused again
      await expect(
        ownerBar.getByRole("button", { name: /^Play$/ }).first(),
      ).toBeVisible({ timeout: 10000 });
    } finally {
      await followerCtx.close();
    }
  });

  test("takeover without explicit resume signal stays paused", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    await playFirstSongAndPause(ownerPage);
    await expect.poll(() => getStoredAudioOwnership(ownerPage)).toBe(true);

    const ownerBar = ownerPage.getByTestId("player-bar");
    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
    );

    try {
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });

      // The owner tab's own (paused) heartbeat can overwrite a single
      // simulated playing heartbeat before the follower renders it, so keep
      // sending it until the follower shows the playing state.
      const followerPauseBtn = followerBar
        .getByRole("button", { name: "Pause" })
        .first();
      await expect(async () => {
        await sendSessionHeartbeat(ownerPage, { isPlaying: true });
        await expect(followerPauseBtn).toBeVisible({ timeout: 2000 });
      }).toPass({ timeout: 15000 });

      // Give the follower tab a user gesture so a later unexpected play()
      // call is not hidden by autoplay policy.
      await followerBar.click({ position: { x: 10, y: 10 } });
      await expect(
        ownerBar.getByRole("button", { name: /^Play$/ }).first(),
      ).toBeVisible({ timeout: 10000 });

      // Simulate an ownership change with no explicit resume request.
      // The follower must stay paused whether it already observed the owner's
      // pause state or was still showing the stale playing state.
      await sendTakeoverCommand(followerPage);

      await expect(
        followerBar.getByRole("button", { name: /^Play$/ }).first(),
      ).toBeVisible({ timeout: 10000 });
      await expect
        .poll(async () => {
          return await followerPage.evaluate(() =>
            Array.from(document.querySelectorAll("audio")).every(
              (audio) => audio.paused,
            ),
          );
        })
        .toBe(true);
    } finally {
      await followerCtx.close();
    }
  });

  test("takeover with explicit resume loads and plays on target follower", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    await playFirstSongAndPause(ownerPage);

    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
    );

    try {
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });

      // Give the target tab user activation so the assertion checks Ferrotune's
      // handoff logic instead of browser autoplay policy.
      await followerBar.click({ position: { x: 10, y: 10 } });

      await sendTakeoverCommand(followerPage, {
        resumePlayback: true,
        positionMs: 1_000,
      });

      await expect
        .poll(() => getCurrentQueuePositionMs(followerPage), { timeout: 10000 })
        .toBe(1000);

      await expect
        .poll(
          async () => {
            const snapshot =
              await getBrowserAudioPlaybackSnapshot(followerPage);
            return snapshot.isPlaying;
          },
          { timeout: 10000 },
        )
        .toBe(true);
      await expect(
        followerBar.getByRole("button", { name: "Pause" }).first(),
      ).toBeVisible({ timeout: 10000 });
    } finally {
      await followerCtx.close();
    }
  });

  test("hidden tab refreshes ownership when foregrounded after takeover", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    await playFirstSongAndPause(ownerPage);

    const ownerBar = ownerPage.getByTestId("player-bar");

    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
    );

    try {
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });

      // Give the follower a user gesture so the explicit resume handoff is not
      // hidden by autoplay policy.
      await followerBar.click({ position: { x: 10, y: 10 } });

      await setDocumentVisibility(ownerPage, "hidden");
      await expect
        .poll(() => ownerPage.evaluate(() => document.visibilityState))
        .toBe("hidden");

      await sendTakeoverCommand(followerPage, { resumePlayback: true });
      await expect.poll(() => getStoredAudioOwnership(followerPage)).toBe(true);
      await sendSessionHeartbeat(followerPage, { isPlaying: true });

      await setDocumentVisibility(ownerPage, "visible");
      await expect
        .poll(() => ownerPage.evaluate(() => document.visibilityState))
        .toBe("visible");

      await expect.poll(() => getStoredAudioOwnership(ownerPage)).toBe(false);
      await expect(
        ownerBar.getByRole("button", { name: "Pause" }).first(),
      ).toBeVisible({ timeout: 10000 });
      await expect.poll(() => allAudioElementsPaused(ownerPage)).toBe(true);
    } finally {
      await followerCtx.close();
    }
  });

  test("follower shuffle/repeat do not restart owner playback", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    // Start playback on owner and immediately pause to avoid songs finishing
    await playFirstSongAndPause(ownerPage);

    const ownerBar = ownerPage.getByTestId("player-bar");

    // Capture time while paused
    const ownerTimeBefore = await getDisplayedCurrentTime(ownerPage);

    // Create follower
    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
    );

    try {
      // Follower auto-joins the owner's session — wait for queue to load
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });

      // Toggle shuffle from FOLLOWER
      const shuffleBtn = followerBar.getByRole("button", { name: "Shuffle" });
      const ownerShuffle = ownerBar.getByRole("button", { name: "Shuffle" });
      const shuffleBefore = await ownerShuffle.getAttribute("aria-pressed");
      await shuffleBtn.click();
      await expect(ownerShuffle).not.toHaveAttribute(
        "aria-pressed",
        shuffleBefore ?? "false",
      );

      // Owner should still be at the same position, still paused
      const ownerTimeAfterShuffle = await getDisplayedCurrentTime(ownerPage);
      expect(ownerTimeAfterShuffle).toBe(ownerTimeBefore);
      await expect(
        ownerBar.getByRole("button", { name: /^Play$/ }).first(),
      ).toBeVisible({ timeout: 5000 });

      // Toggle repeat from FOLLOWER
      const repeatBtn = followerBar.getByRole("button", { name: "Repeat" });
      const ownerRepeat = ownerBar.getByRole("button", { name: "Repeat" });
      const repeatBefore = await ownerRepeat.getAttribute("data-repeat-mode");
      await repeatBtn.click();
      await expect(ownerRepeat).not.toHaveAttribute(
        "data-repeat-mode",
        repeatBefore ?? "off",
      );

      const ownerTimeAfterRepeat = await getDisplayedCurrentTime(ownerPage);
      expect(ownerTimeAfterRepeat).toBe(ownerTimeBefore);
      await expect(
        ownerBar.getByRole("button", { name: /^Play$/ }).first(),
      ).toBeVisible({ timeout: 5000 });
    } finally {
      await followerCtx.close();
    }
  });

  test("follower volume change affects owner playback", async ({
    authenticatedPage: ownerPage,
    server,
    browser,
  }) => {
    // Start playback on owner and immediately pause
    await playFirstSongAndPause(ownerPage);

    const ownerBar = ownerPage.getByTestId("player-bar");

    // Create follower
    const baseURL =
      ownerPage.url().split("/")[0] + "//" + ownerPage.url().split("/")[2];
    const { context: followerCtx, page: followerPage } = await createSecondTab(
      browser,
      server,
      baseURL,
    );

    try {
      // Follower auto-joins the owner's session — wait for queue to load
      const followerBar = followerPage.getByTestId("player-bar");
      await expect(followerBar).toContainText(/Song/, { timeout: 15000 });

      // Mute from follower
      const muteBtn = followerBar
        .getByRole("button", { name: /volume|mute/i })
        .first();
      await muteBtn.click();

      // Owner should now be muted too
      await expect(
        ownerBar.getByRole("button", { name: /unmute/i }).first(),
      ).toBeVisible({ timeout: 10000 });

      // Unmute from follower
      const unmuteBtn = followerBar
        .getByRole("button", { name: /unmute/i })
        .first();
      await unmuteBtn.click();

      // Owner should be unmuted
      await expect(
        ownerBar.getByRole("button", { name: /volume|mute/i }).first(),
      ).toBeVisible({ timeout: 10000 });
    } finally {
      await followerCtx.close();
    }
  });

  test("queue add/remove does not restart playback on owner", async ({
    authenticatedPage: page,
  }) => {
    // Start playback and pause immediately to freeze position
    await playFirstSongAndPause(page);

    const playerBar = page.getByTestId("player-bar");
    const playBtn = playerBar.getByRole("button", { name: /^Play$/ }).first();
    const pauseBtn = playerBar.getByRole("button", { name: "Pause" }).first();

    const timeBeforeAdd = await getDisplayedCurrentTime(page);

    // Navigate to songs library and add a song to queue via context menu
    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    const songRow = page.locator('[data-testid="song-row"]').first();
    await songRow.click({ button: "right" });
    const contextMenu = page.locator('[data-slot="context-menu-content"]');
    await expect(contextMenu).toBeVisible({ timeout: 5000 });
    const addResponse = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/queue/add" &&
        response.request().method() === "POST",
    );
    await contextMenu.getByRole("menuitem", { name: /add to queue/i }).click();
    expect((await addResponse).ok()).toBe(true);

    // Should still be paused and at approximately the same time (allow 1s drift from pause delay)
    const timeAfterAdd = await getDisplayedCurrentTime(page);
    expect(Math.abs(timeAfterAdd - timeBeforeAdd)).toBeLessThanOrEqual(1);
    await expect(playBtn).toBeVisible({ timeout: 5000 });

    // Now open the queue panel and remove a non-current song
    const queueButton = page
      .locator("footer")
      .getByRole("button", { name: /queue/i })
      .first();
    await queueButton.click();
    await expect(
      page.getByRole("heading", { name: "Queue", exact: true }),
    ).toBeVisible({ timeout: 10000 });

    // Right-click a non-current song in the queue to remove it
    // Find a queue item that is NOT the currently playing track
    const queueItems = page.locator('[data-testid="queue-item"]');
    const queueItemCount = await queueItems.count();

    if (queueItemCount > 1) {
      // Click the last queue item's context menu
      const lastItem = queueItems.last();
      await lastItem.click({ button: "right" });
      const queueContextMenu = page.locator(
        '[data-slot="context-menu-content"]',
      );
      const removeOption = queueContextMenu.getByRole("menuitem", {
        name: /remove from queue/i,
      });
      if (await removeOption.isVisible({ timeout: 2000 }).catch(() => false)) {
        const removeResponse = page.waitForResponse(
          (response) =>
            /^\/api\/queue\/\d+$/.test(new URL(response.url()).pathname) &&
            response.request().method() === "DELETE",
        );
        await removeOption.click();
        expect((await removeResponse).ok()).toBe(true);
        await expect(queueItems).toHaveCount(queueItemCount - 1);

        // Should still be paused and at approximately the same time
        const timeAfterRemove = await getDisplayedCurrentTime(page);
        expect(Math.abs(timeAfterRemove - timeBeforeAdd)).toBeLessThanOrEqual(
          1,
        );
        await expect(playBtn).toBeVisible({ timeout: 5000 });
      }
    }

    // Resume playback — should continue from where it was
    await playBtn.click();
    await expect(pauseBtn).toBeVisible({ timeout: 5000 });
  });
});
