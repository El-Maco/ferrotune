/**
 * Queue management tests - Queue panel and interactions
 */

import {
  test,
  expect,
  playFirstSong,
  waitForPlayerReady,
  resetState,
} from "./fixtures";
import {
  pausePlayback,
  setServerPreference,
  waitForServerPreference,
} from "./app-helpers";
import { openQueuePanel } from "./queue-helpers";
import type { Page } from "@playwright/test";

async function playFilteredFlacTrack(page: Page, trackName = "FLAC Track One") {
  await page.goto("/library/songs");

  const filterInput = page.getByLabel("Filter library items");
  await expect(filterInput).toBeVisible({ timeout: 10000 });

  const filteredSearchResponse = page.waitForResponse((response) => {
    if (response.status() !== 200 || response.request().method() !== "GET") {
      return false;
    }

    const url = new URL(response.url());
    return (
      url.pathname === "/api/search" &&
      url.searchParams.get("query") === "FLAC" &&
      url.searchParams.get("songOffset") === "0"
    );
  });
  await filterInput.fill("FLAC");
  await filteredSearchResponse;
  await expect(page.locator('[data-testid="song-row"]').first()).toContainText(
    "FLAC Track One",
    { timeout: 10000 },
  );
  await expect(
    page.locator('[data-testid="song-row"]').filter({ hasText: "First Song" }),
  ).toHaveCount(0, { timeout: 10000 });

  const flacRow = page
    .locator('[data-testid="song-row"]')
    .filter({ hasText: trackName })
    .first();
  await expect(flacRow).toBeVisible({ timeout: 10000 });
  const startQueueResponse = page.waitForResponse(
    (response) =>
      response.url().includes("/api/queue/start") &&
      response.request().method() === "POST" &&
      response.status() === 200,
    { timeout: 10000 },
  );
  await flacRow.hover();
  await flacRow.getByRole("button", { name: /^play$/i }).click({ force: true });
  await startQueueResponse;
  await waitForPlayerReady(page);
  await expect(page.getByTestId("player-bar")).toContainText(trackName, {
    timeout: 10000,
  });
}

async function queueFromContextMenu(page: Page, title: string, action: RegExp) {
  const row = page
    .locator('[data-testid="song-row"]')
    .filter({ hasText: title })
    .first();
  await expect(row).toBeVisible({ timeout: 10000 });
  await row.click({ button: "right" });
  const menu = page.locator(
    '[data-slot="context-menu-content"][data-state="open"]',
  );
  await expect(menu).toBeVisible({ timeout: 5000 });
  const response = page.waitForResponse(
    (candidate) =>
      candidate.url().includes("/api/queue/add") &&
      candidate.request().method() === "POST" &&
      candidate.status() === 200,
  );
  await menu.getByRole("menuitem", { name: action }).click();
  return response;
}

test.describe.serial("Queue Management", () => {
  // Reset all server state before each test for isolation
  test.beforeEach(async ({ authenticatedPage: page, server }) => {
    await resetState(page, server);
    await page.reload();
  });

  test("can open queue panel and see empty state", async ({
    authenticatedPage: page,
  }) => {
    await page.goto("/");

    const queuePanel = await openQueuePanel(page);

    // Clear queue if needed
    const clearButton = queuePanel.getByRole("button", { name: /^Clear/ });
    if (await clearButton.isVisible({ timeout: 2000 }).catch(() => false)) {
      await clearButton.click({ force: true });
      const clearResponse = page.waitForResponse(
        (response) =>
          new URL(response.url()).pathname === "/api/queue" &&
          response.request().method() === "DELETE",
      );
      await page
        .getByRole("menuitem", { name: /clear all/i })
        .click({ force: true });
      expect((await clearResponse).ok()).toBe(true);
    }

    await expect(
      queuePanel.getByRole("heading", { name: "Your queue is empty" }),
    ).toBeVisible({ timeout: 15000 });
  });

  test("playing a song populates queue with album tracks", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);

    const queuePanel = await openQueuePanel(page);

    // Queue should show all Test Album tracks
    await expect(queuePanel.getByText("First Song")).toBeVisible();
    await expect(queuePanel.getByText("Second Song")).toBeVisible();
    await expect(queuePanel.getByText("Third Song")).toBeVisible();
  });

  test("play next prepends and clear up next keeps the album playing", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await expect(page.locator("footer")).toContainText("First Song");

    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    await queueFromContextMenu(page, "FLAC Track One", /play next/i);
    await queueFromContextMenu(page, "FLAC Track Two", /add to queue/i);

    const queuePanel = await openQueuePanel(page);
    const rows = queuePanel.locator('[data-testid="queue-item"]');
    await expect(rows.first()).toContainText("First Song");
    await expect(rows.nth(1)).toContainText("FLAC Track One");
    await expect(rows.nth(1)).toHaveAttribute("data-origin", "upNext");
    await expect(
      queuePanel.getByText("Up next", { exact: true }),
    ).toBeVisible();
    await expect(rows.nth(2)).toContainText("FLAC Track Two");
    await expect(rows.nth(2)).toHaveAttribute("data-origin", "upNext");
    await expect(rows.nth(3)).toContainText("Second Song");
    await expect(rows.nth(3)).toHaveAttribute("data-origin", "source");
    await expect(queuePanel.getByText("2 up next")).toHaveCount(0);

    await queuePanel.getByRole("button", { name: /^Clear/ }).click();
    const clearUpNextResponse = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/queue/up-next" &&
        response.request().method() === "DELETE",
    );
    await page
      .getByRole("menuitem", { name: /clear up next/i })
      .click({ force: true });
    expect((await clearUpNextResponse).ok()).toBe(true);

    await expect(rows.first()).toContainText("First Song");
    await expect(rows.nth(1)).toContainText("Second Song");
    await expect(queuePanel.getByText("FLAC Track One")).toHaveCount(0);
    await expect(page.locator("footer")).toContainText("First Song");
  });

  test("moving a playlist row above the current keeps the same song playing", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await expect(page.locator("footer")).toContainText("First Song");

    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });
    await queueFromContextMenu(page, "FLAC Track One", /play next/i);

    const queuePanel = await openQueuePanel(page);
    const rows = queuePanel.locator('[data-testid="queue-item"]');
    await expect(rows.first()).toContainText("First Song");
    await expect(rows.nth(1)).toContainText("FLAC Track One");

    const third = rows.filter({ hasText: "Third Song" }).first();
    const first = rows.filter({ hasText: "First Song" }).first();
    await third.hover();
    const handle = third.getByRole("button", { name: /reorder Third Song/i });
    const handleBox = await handle.boundingBox();
    const firstBox = await first.boundingBox();
    if (!handleBox || !firstBox) throw new Error("queue rows not laid out");

    const moveResponse = page.waitForResponse(
      (response) =>
        response.url().includes("/api/queue/move") &&
        response.request().method() === "POST" &&
        response.status() === 200,
    );
    await page.mouse.move(
      handleBox.x + handleBox.width / 2,
      handleBox.y + handleBox.height / 2,
    );
    await page.mouse.down();
    await page.mouse.move(
      handleBox.x + handleBox.width / 2,
      firstBox.y + firstBox.height / 2,
      { steps: 12 },
    );
    await expect(page.getByTestId("reorder-drop-line")).toBeVisible();
    await page.mouse.up();
    await moveResponse;

    const currentRow = rows.filter({ hasText: "First Song" }).first();
    await expect(currentRow).toHaveAttribute("data-queue-position", "1");
    await expect(currentRow).toHaveAttribute("data-current", "true");
    await expect(
      rows.filter({ hasText: "Third Song" }).first(),
    ).toHaveAttribute("data-queue-position", "0");
    await expect(page.locator("footer")).toContainText("First Song");
  });

  test("drag moves songs between the playlist and up next", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await expect(page.locator("footer")).toContainText("First Song");

    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });
    await queueFromContextMenu(page, "FLAC Track One", /play next/i);

    const queuePanel = await openQueuePanel(page);
    const rows = queuePanel.locator('[data-testid="queue-item"]');
    await expect(rows.first()).toContainText("First Song");
    await expect(rows.nth(1)).toContainText("FLAC Track One");

    async function dragRowOnto(sourceTitle: string, targetTitle: string) {
      const source = rows.filter({ hasText: sourceTitle }).first();
      const target = rows.filter({ hasText: targetTitle }).first();
      await source.hover();
      const handle = source.getByRole("button", {
        name: new RegExp(`Reorder ${sourceTitle}`, "i"),
      });
      const handleBox = await handle.boundingBox();
      const targetBox = await target.boundingBox();
      if (!handleBox || !targetBox) throw new Error("queue rows not laid out");

      const moveResponse = page.waitForResponse(
        (response) =>
          response.url().includes("/api/queue/move") &&
          response.request().method() === "POST" &&
          response.status() === 200,
      );
      await page.mouse.move(
        handleBox.x + handleBox.width / 2,
        handleBox.y + handleBox.height / 2,
      );
      await page.mouse.down();
      await page.mouse.move(
        handleBox.x + handleBox.width / 2,
        targetBox.y + targetBox.height / 2,
        { steps: 12 },
      );
      await expect(page.getByTestId("reorder-drop-line")).toBeVisible();
      await page.mouse.up();
      await moveResponse;
    }

    // Playlist -> up next: Third Song moves before FLAC Track One.
    await dragRowOnto("Third Song", "FLAC Track One");
    await expect(
      rows.filter({ hasText: "Third Song" }).first(),
    ).toHaveAttribute("data-origin", "upNext");
    await expect(
      rows.filter({ hasText: "Third Song" }).first(),
    ).toHaveAttribute("data-queue-position", "1");
    await expect(
      rows.filter({ hasText: "FLAC Track One" }).first(),
    ).toHaveAttribute("data-queue-position", "2");

    // Up next -> playlist: FLAC Track One moves before Second Song.
    await dragRowOnto("FLAC Track One", "Second Song");
    await expect(
      rows.filter({ hasText: "FLAC Track One" }).first(),
    ).toHaveAttribute("data-origin", "source");
    await expect(
      rows.filter({ hasText: "FLAC Track One" }).first(),
    ).toHaveAttribute("data-queue-position", "3");
    await expect(
      rows.filter({ hasText: "Second Song" }).first(),
    ).toHaveAttribute("data-queue-position", "2");
    await expect(
      rows.filter({ hasText: "Third Song" }).first(),
    ).toHaveAttribute("data-origin", "upNext");
    await expect(page.locator("footer")).toContainText("First Song");
  });

  test("playing a playlist row past up next highlights the right song", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await expect(page.locator("footer")).toContainText("First Song");

    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });
    await queueFromContextMenu(page, "FLAC Track One", /play next/i);
    await queueFromContextMenu(page, "FLAC Track Two", /add to queue/i);

    const queuePanel = await openQueuePanel(page);
    const rows = queuePanel.locator('[data-testid="queue-item"]');
    const second = rows.filter({ hasText: "Second Song" }).first();
    await expect(second).toHaveAttribute("data-queue-position", "3");

    const positionResponse = page.waitForResponse(
      (response) =>
        response.url().includes("/api/queue/position") &&
        response.request().method() === "POST" &&
        response.status() === 200,
    );
    await second.hover();
    await second.getByRole("button", { name: "Play Second Song" }).click();
    await positionResponse;

    // Jumping past the up-next block reflows it below the new current track.
    const currentRow = rows.filter({ hasText: "Second Song" }).first();
    await expect(currentRow).toHaveAttribute("data-queue-position", "1");
    await expect(currentRow).toHaveAttribute("data-current", "true");
    await expect(
      rows.filter({ hasText: "FLAC Track One" }).first(),
    ).toHaveAttribute("data-queue-position", "2");
    await expect(page.locator("footer")).toContainText("Second Song");
  });

  test("queue item play button changes current track", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await expect(page.locator("footer")).toContainText("First Song");

    const queuePanel = await openQueuePanel(page);
    const thirdQueueItem = queuePanel
      .locator('[data-testid="queue-item"]')
      .filter({ hasText: "Third Song" })
      .first();

    await expect(thirdQueueItem).toBeVisible({ timeout: 5000 });
    await thirdQueueItem.hover();
    await thirdQueueItem
      .getByRole("button", { name: "Play Third Song" })
      .click();

    await expect(page.locator("footer")).toContainText("Third Song");
  });

  test("library songs marks the played row as current", async ({
    authenticatedPage: page,
  }) => {
    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    const flacRow = page
      .locator('[data-testid="song-row"]')
      .filter({ hasText: "FLAC Track One" })
      .first();

    await expect(flacRow).toBeVisible({ timeout: 10000 });
    await flacRow.dblclick();
    await waitForPlayerReady(page);

    const playerBar = page.getByTestId("player-bar");
    await expect(playerBar).toContainText("FLAC Track One", {
      timeout: 10000,
    });

    // Playback may not have auto-started after /api/queue/start (e.g. under
    // heavy CPU load or browser autoplay throttling, the audio element can
    // settle in a paused state). Click Play first if needed so that the
    // Pause control becomes available; the spec only checks that the row
    // and card are tagged as the current track after pausing.
    const pauseButton = playerBar
      .getByRole("button", { name: /^Pause$/ })
      .first();
    const playButton = playerBar
      .getByRole("button", { name: /^Play$/ })
      .first();
    // Wait for the bar's control to render before probing its state: the bar
    // can appear before the button does, and a premature probe sends the spec
    // down the "click Play" path while playback is already starting.
    await expect(
      playerBar.getByRole("button", { name: /^(Play|Pause)$/ }).first(),
    ).toBeVisible({ timeout: 10000 });
    if (!(await pauseButton.isVisible().catch(() => false))) {
      // Playback can also start late: the queue/start response may land after
      // the probe above, the control then flips to Pause, and this click can
      // never be satisfied. Tolerate that — the assertion below still requires
      // playback to be running.
      await playButton.click({ timeout: 10000 }).catch(() => undefined);
    }
    await expect(pauseButton).toBeVisible({ timeout: 10000 });
    await pauseButton.click();
    await expect(flacRow).toHaveAttribute("data-current-track", "true", {
      timeout: 10000,
    });
    await expect(
      page.locator('[data-testid="song-row"][data-current-track="true"]'),
    ).toHaveCount(1);
  });

  test("search terms can be excluded from queue materialization", async ({
    authenticatedPage: page,
  }) => {
    await setServerPreference(page, "apply-search-terms-to-queue", true);
    await page.reload();
    await waitForServerPreference(page, "apply-search-terms-to-queue", true);

    await playFilteredFlacTrack(page);

    let queuePanel = await openQueuePanel(page);
    await expect(queuePanel.getByText("FLAC Track One")).toBeVisible({
      timeout: 10000,
    });
    await expect(
      queuePanel
        .locator('[data-testid="queue-item"]')
        .filter({ hasText: "First Song" }),
    ).toHaveCount(0);

    await setServerPreference(page, "apply-search-terms-to-queue", false);
    await page.reload();
    await waitForServerPreference(page, "apply-search-terms-to-queue", false);

    await playFilteredFlacTrack(page, "FLAC Track Two");

    queuePanel = await openQueuePanel(page);
    await expect(
      queuePanel
        .locator('[data-testid="queue-item"]')
        .filter({ hasText: "First Song" }),
    ).toBeVisible({ timeout: 10000 });
  });

  test("removing an earlier queue item keeps the same current track", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);

    const playerBar = page.getByTestId("player-bar");
    await expect(playerBar).toContainText("First Song");
    await playerBar.getByRole("button", { name: /next/i }).click();
    await expect(playerBar).toContainText("Second Song");

    const queuePanel = await openQueuePanel(page);
    const firstQueueItem = queuePanel
      .locator('[data-testid="queue-item"]')
      .filter({ hasText: "First Song" })
      .first();

    await expect(firstQueueItem).toBeVisible({ timeout: 5000 });
    await firstQueueItem.click({ button: "right" });

    const contextMenu = page.locator('[data-slot="context-menu-content"]');
    const removeItem = contextMenu.getByRole("menuitem", {
      name: /remove from queue/i,
    });
    await expect(removeItem).toBeVisible({ timeout: 5000 });
    await removeItem.click();

    await expect(playerBar).toContainText("Second Song");
    await expect(
      queuePanel
        .locator('[data-testid="queue-item"]')
        .filter({ hasText: "First Song" }),
    ).toHaveCount(0);
  });

  test("queue panel renders visible rows without requiring a scroll nudge", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);

    const queuePanel = await openQueuePanel(page);

    // Assert that real queue items are rendered (not just placeholders).
    // This regression test guards against the virtualization race where the
    // visible range is computed while the animated sidebar still has zero/too
    // small dimensions, leaving only skeleton rows until the user scrolls.
    await expect(
      queuePanel.locator('[data-testid="queue-item"]').first(),
    ).toBeVisible({ timeout: 10000 });
    await expect(queuePanel.getByText("First Song")).toBeVisible();
    await expect(queuePanel.getByText("Second Song")).toBeVisible();
    await expect(queuePanel.getByText("Third Song")).toBeVisible();
  });

  test("queue sheet on mobile viewport renders visible rows without scrolling", async ({
    authenticatedPage: page,
  }) => {
    // Use a mobile viewport so the queue renders as a sheet inside the
    // fullscreen player instead of the desktop sidebar.
    await page.setViewportSize({ width: 375, height: 667 });
    await page.goto("/");

    await playFirstSong(page);
    await waitForPlayerReady(page);

    // Open the fullscreen player, then the queue sheet
    await page.getByTestId("player-bar").click();
    const fullscreenQueueButton = page
      .locator('[data-fullscreen-player="true"]')
      .getByRole("button", { name: "Queue" })
      .first();
    await expect(fullscreenQueueButton).toBeVisible({ timeout: 10000 });
    await fullscreenQueueButton.click();

    const queuePanel = page.locator('[role="dialog"]').filter({
      has: page.getByRole("heading", { name: "Queue" }),
    });
    await expect(
      queuePanel.locator('[data-testid="queue-item"]').first(),
    ).toBeVisible({ timeout: 10000 });
    await expect(queuePanel.getByText("First Song")).toBeVisible();
    await expect(queuePanel.getByText("Second Song")).toBeVisible();
    await expect(queuePanel.getByText("Third Song")).toBeVisible();
  });

  test("dragging a queue row by its handle reorders the queue", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    const queuePanel = await openQueuePanel(page);
    const rows = queuePanel.locator('[data-testid="queue-item"]');
    await expect(rows).toHaveCount(3);
    const third = rows.filter({ hasText: "Third Song" });
    const second = rows.filter({ hasText: "Second Song" });
    await third.hover();
    const handle = third.getByRole("button", { name: "Reorder Third Song" });
    const handleBox = await handle.boundingBox();
    const secondBox = await second.boundingBox();
    if (!handleBox || !secondBox) throw new Error("queue rows not laid out");

    const startY = handleBox.y + handleBox.height / 2;
    await page.mouse.move(handleBox.x + handleBox.width / 2, startY);
    await page.mouse.down();
    // Move in steps so pointermove fires like a real drag.
    const targetY = secondBox.y + secondBox.height / 2;
    await page.mouse.move(handleBox.x + handleBox.width / 2, targetY, {
      steps: 8,
    });
    await expect(page.getByTestId("reorder-drop-line")).toBeVisible();
    const moved = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/queue/move" && response.ok(),
    );
    await page.mouse.up();
    await moved;

    await expect(queuePanel.locator('[data-queue-position="1"]')).toContainText(
      "Third Song",
    );
    await expect(queuePanel.locator('[data-queue-position="2"]')).toContainText(
      "Second Song",
    );
    // Dropped right below the playing track, so it's queued in up next.
    await expect(
      queuePanel.locator('[data-queue-position="1"]'),
    ).toHaveAttribute("data-origin", "upNext");
    await expect(
      queuePanel.getByText("Up next", { exact: true }),
    ).toBeVisible();

    // The player follows the new order; once played, the song is ordinary
    // history and up next is empty again.
    const playerBar = page.getByTestId("player-bar");
    await playerBar.getByRole("button", { name: /next/i }).click();
    await expect(playerBar).toContainText("Third Song");
    await expect(queuePanel.locator('[data-current="true"]')).toHaveAttribute(
      "data-origin",
      "source",
    );
    await expect(queuePanel.getByText("Up next", { exact: true })).toHaveCount(
      0,
    );
  });

  test("queue handles reorder with the keyboard", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    const queuePanel = await openQueuePanel(page);
    const handle = queuePanel.getByRole("button", {
      name: "Reorder Second Song",
    });
    await handle.focus();
    await page.keyboard.press("ArrowDown");
    await expect(queuePanel.locator('[data-queue-position="2"]')).toContainText(
      "Second Song",
    );
  });

  test("genre card adds the whole genre through a server source", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    await page.goto("/library/genres");
    const card = page.getByText("Electronic", { exact: true }).first();
    await expect(card).toBeVisible();
    const added = page.waitForRequest(
      (request) =>
        new URL(request.url()).pathname === "/api/queue/add" &&
        request.method() === "POST",
    );
    await card.click({ button: "right" });
    await page.getByRole("menuitem", { name: /add to queue/i }).click();
    const body = (await added).postDataJSON();
    expect(body.sources).toEqual([
      { sourceType: "genre", sourceId: "Electronic" },
    ]);

    // The two Electronic tracks follow the three album tracks.
    const queuePanel = await openQueuePanel(page);
    await expect(queuePanel.locator('[data-testid="queue-item"]')).toHaveCount(
      5,
    );
  });

  test("Files Add All to Queue adds the folder through a server source", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    await page.goto("/library/files?libraryId=1");
    await expect(page.getByRole("button", { name: "Play All" })).toBeVisible();
    const added = page.waitForRequest(
      (request) =>
        new URL(request.url()).pathname === "/api/queue/add" &&
        request.method() === "POST",
    );
    await page.getByRole("button", { name: "Folder options" }).click();
    await page.getByRole("menuitem", { name: /add all to queue/i }).click();
    const body = (await added).postDataJSON();
    expect(body.sources).toEqual([{ sourceType: "directory", sourceId: "1:" }]);
  });

  test("the playing row can be dragged and stays current", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    const queuePanel = await openQueuePanel(page);
    const rows = queuePanel.locator('[data-testid="queue-item"]');
    await expect(rows).toHaveCount(3);
    const first = rows.filter({ hasText: "First Song" });
    await first.hover();
    const handle = first.getByRole("button", { name: "Reorder First Song" });
    const handleBox = await handle.boundingBox();
    const lastBox = await rows.filter({ hasText: "Third Song" }).boundingBox();
    if (!handleBox || !lastBox) throw new Error("queue rows not laid out");

    const x = handleBox.x + handleBox.width / 2;
    await page.mouse.move(x, handleBox.y + handleBox.height / 2);
    await page.mouse.down();
    await page.mouse.move(x, lastBox.y + lastBox.height / 2, { steps: 10 });
    const moved = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/queue/move" && response.ok(),
    );
    await page.mouse.up();
    await moved;

    const current = queuePanel.locator('[data-current="true"]');
    await expect(current).toHaveAttribute("data-queue-position", "2");
    await expect(current).toContainText("First Song");
    await expect(page.getByTestId("player-bar")).toContainText("First Song");
  });

  test("the playing row offers Move to Position", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    const queuePanel = await openQueuePanel(page);
    await queuePanel
      .locator('[data-current="true"]')
      .click({ button: "right" });
    await page.getByRole("menuitem", { name: /move to position/i }).click();
    const dialog = page.getByRole("dialog").filter({ hasText: /position/i });
    await dialog.getByRole("spinbutton").fill("2");
    await dialog.getByRole("button", { name: /^move$/i }).click();

    const current = queuePanel.locator('[data-current="true"]');
    await expect(current).toHaveAttribute("data-queue-position", "1");
    await expect(current).toContainText("First Song");
  });

  test("Files Add All to Queue honors the active filter", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);

    await page.goto("/library/files?libraryId=1");
    await expect(page.getByRole("button", { name: "Play All" })).toBeVisible();
    const filtered = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/directory" &&
        new URL(response.url()).searchParams.get("filter") === "Test",
    );
    await page.getByLabel("Filter library items").fill("Test");
    await filtered;

    const added = page.waitForRequest(
      (request) =>
        new URL(request.url()).pathname === "/api/queue/add" &&
        request.method() === "POST",
    );
    await page.getByRole("button", { name: "Folder options" }).click();
    await page.getByRole("menuitem", { name: /add all to queue/i }).click();
    expect((await added).postDataJSON().sources).toEqual([
      { sourceType: "directory", sourceId: "1:", filters: { filter: "Test" } },
    ]);
  });

  test("desktop fullscreen player shows the queue beside it", async ({
    authenticatedPage: page,
  }) => {
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);
    await page
      .getByTestId("player-bar")
      .getByRole("button", { name: "Fullscreen", exact: true })
      .click();

    const panel = page.getByTestId("fullscreen-queue-panel");
    await expect(panel).toBeVisible();
    await expect(panel.locator('[data-testid="queue-item"]')).toHaveCount(3);

    // The Queue button toggles the panel, and the choice is remembered.
    const queueButton = page
      .locator('[data-fullscreen-player="true"]')
      .getByRole("button", { name: "Queue", exact: true });
    await queueButton.click();
    await expect(panel).toBeHidden();
    await queueButton.click();
    await expect(panel).toBeVisible();
    await panel.getByRole("button", { name: "Close queue" }).click();
    await expect(panel).toBeHidden();
    await expect(queueButton).toHaveAttribute("aria-pressed", "false");
  });

  test("narrow fullscreen player keeps the queue drawer", async ({
    authenticatedPage: page,
  }) => {
    await page.setViewportSize({ width: 1024, height: 800 });
    await playFirstSong(page);
    await waitForPlayerReady(page);
    await pausePlayback(page);
    await page
      .getByTestId("player-bar")
      .getByRole("button", { name: "Fullscreen", exact: true })
      .click();

    await expect(page.getByTestId("fullscreen-queue-panel")).toHaveCount(0);
    await page
      .locator('[data-fullscreen-player="true"]')
      .getByRole("button", { name: "Queue", exact: true })
      .click();
    await expect(
      page.getByRole("dialog").locator('[data-testid="queue-item"]'),
    ).toHaveCount(3);
  });
});
