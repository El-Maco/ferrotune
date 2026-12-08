/**
 * Context menu tests - Right-click menus for songs, albums, artists
 */

import {
  test,
  expect,
  playFirstSong,
  resetState,
  waitForPlayerReady,
} from "./fixtures";
import { openQueuePanel } from "./queue-helpers";
import { pausePlayback } from "./app-helpers";

async function openContextMenu(
  page: import("@playwright/test").Page,
  element: import("@playwright/test").Locator,
) {
  await element.click({ button: "right" });
  const contextMenu = page.locator(
    '[data-slot="context-menu-content"][data-state="open"]',
  );
  await expect(contextMenu).toBeVisible({ timeout: 5000 });
  return contextMenu;
}

test.describe("Context Menus", () => {
  test.beforeEach(async ({ authenticatedPage: page, server }) => {
    await resetState(page, server);
    await page.reload();
  });

  test("song context menu has all actions and can play", async ({
    authenticatedPage: page,
  }) => {
    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    const songRow = page.locator('[data-testid="song-row"]').first();
    const contextMenu = await openContextMenu(page, songRow);

    // Check for expected menu items
    await expect(
      contextMenu.getByRole("menuitem", { name: /^play$/i }),
    ).toBeVisible();
    await expect(
      contextMenu.getByRole("menuitem", { name: /play next/i }),
    ).toBeVisible();
    await expect(
      contextMenu.getByRole("menuitem", { name: /add to queue/i }),
    ).toBeVisible();
    await expect(
      contextMenu.getByRole("menuitem", { name: /add to playlist/i }),
    ).toBeVisible();

    // Play the song
    await contextMenu.getByRole("menuitem", { name: /^play$/i }).click();
    await waitForPlayerReady(page);
    await expect(page.getByTestId("player-bar")).toBeVisible();
  });

  test("song detail rows copy values to the clipboard", async ({
    authenticatedPage: page,
  }) => {
    const appOrigin = new URL(page.url()).origin;
    await page
      .context()
      .grantPermissions(["clipboard-read", "clipboard-write"], {
        origin: appOrigin,
      });
    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    const songRow = page
      .locator('[data-testid="song-row"]')
      .filter({ hasText: "First Song" })
      .first();
    const contextMenu = await openContextMenu(page, songRow);
    await contextMenu.getByRole("menuitem", { name: /view details/i }).click();

    await expect(
      page.getByRole("dialog", { name: /track details/i }),
    ).toBeVisible({ timeout: 10000 });

    await page.getByTestId("detail-row-Artist").click();
    await expect
      .poll(() => page.evaluate(() => navigator.clipboard.readText()))
      .toBe("Test Artist");
  });

  test("album card context menu can play and shuffle", async ({
    authenticatedPage: page,
  }) => {
    await page.goto("/library/albums");

    // Switch to grid view to get media cards
    const gridViewButton = page.getByRole("button", { name: /grid view/i });
    await expect(gridViewButton).toBeVisible({ timeout: 10000 });
    await gridViewButton.click();

    await page.waitForSelector('[data-testid="media-card"]', {
      timeout: 10000,
    });

    const albumCard = page.locator('[data-testid="media-card"]').first();
    const contextMenu = await openContextMenu(page, albumCard);

    await expect(
      contextMenu.getByRole("menuitem", { name: /^play$/i }),
    ).toBeVisible();
    await expect(
      contextMenu.getByRole("menuitem", { name: /shuffle/i }),
    ).toBeVisible();

    // Play the album
    await contextMenu.getByRole("menuitem", { name: /^play$/i }).click();
    await waitForPlayerReady(page);
  });

  test("artist card context menu can play and shuffle", async ({
    authenticatedPage: page,
  }) => {
    await page.goto("/library/artists");

    // Switch to grid view
    const gridViewButton = page.getByRole("button", { name: /grid view/i });
    await expect(gridViewButton).toBeVisible({ timeout: 10000 });
    await gridViewButton.click();
    await page.waitForSelector('[data-testid="media-card"]', {
      timeout: 10000,
    });

    const artistCard = page.locator('[data-testid="media-card"]').first();
    const contextMenu = await openContextMenu(page, artistCard);

    // Artist context menu uses "Play All" and "Shuffle All"
    await expect(
      contextMenu.getByRole("menuitem", { name: /play all/i }),
    ).toBeVisible();
    await expect(
      contextMenu.getByRole("menuitem", { name: /shuffle all/i }),
    ).toBeVisible();
  });

  test("play next inserts immediately after the current song", async ({
    authenticatedPage: page,
  }) => {
    await Promise.all([
      page.waitForResponse(
        (resp) =>
          resp.url().includes("/api/queue/start") && resp.status() === 200,
      ),
      playFirstSong(page),
    ]);
    await waitForPlayerReady(page);

    const playerBar = page.getByTestId("player-bar");
    await expect(playerBar).toContainText("First Song", { timeout: 10000 });
    await expect(
      playerBar.getByRole("button", { name: /^Pause$/ }),
    ).toBeVisible({ timeout: 15000 });
    await playerBar.getByRole("button", { name: /next/i }).click();
    await expect(playerBar).toContainText("Second Song", { timeout: 10000 });

    // Pause playback so the short test fixtures don't end while we navigate
    // back to the song list and exercise the context menus.
    await pausePlayback(page);

    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    const flacTrackOne = page
      .locator('[data-testid="song-row"]')
      .filter({ hasText: "FLAC Track One" })
      .first();
    const flacTrackTwo = page
      .locator('[data-testid="song-row"]')
      .filter({ hasText: "FLAC Track Two" })
      .first();

    await (
      await openContextMenu(page, flacTrackOne)
    )
      .getByRole("menuitem", { name: /play next/i })
      .click();
    await (
      await openContextMenu(page, flacTrackTwo)
    )
      .getByRole("menuitem", { name: /play next/i })
      .click();

    await expect(playerBar).toContainText("Second Song", { timeout: 10000 });

    const queuePanel = await openQueuePanel(page);
    const queueItems = queuePanel.locator('[data-testid="queue-item"]');

    await expect(queueItems.nth(0)).toContainText("First Song");
    await expect(queueItems.nth(1)).toContainText("Second Song");
    await expect(queueItems.nth(2)).toContainText("FLAC Track Two");
    await expect(queueItems.nth(3)).toContainText("FLAC Track One");
    await expect(queueItems.nth(4)).toContainText("Third Song");
  });

  test("play next inserts immediately after the current song when shuffle is enabled", async ({
    authenticatedPage: page,
  }) => {
    await Promise.all([
      page.waitForResponse(
        (resp) =>
          resp.url().includes("/api/queue/start") && resp.status() === 200,
      ),
      playFirstSong(page),
    ]);
    await waitForPlayerReady(page);

    const playerBar = page.getByTestId("player-bar");
    await expect(playerBar).toContainText("First Song", { timeout: 10000 });
    await expect(
      playerBar.getByRole("button", { name: /^Pause$/ }),
    ).toBeVisible({ timeout: 15000 });
    await playerBar.getByRole("button", { name: /shuffle/i }).click();
    await expect(playerBar).toContainText("First Song", { timeout: 10000 });

    // Pause playback so the short (~3s) test fixture doesn't end during
    // the subsequent navigation and context-menu interactions.
    await pausePlayback(page);

    await page.goto("/library/songs");
    await page.waitForSelector('[data-testid="song-row"]', { timeout: 10000 });

    const flacTrackOne = page
      .locator('[data-testid="song-row"]')
      .filter({ hasText: "FLAC Track One" })
      .first();
    const flacTrackTwo = page
      .locator('[data-testid="song-row"]')
      .filter({ hasText: "FLAC Track Two" })
      .first();

    await (
      await openContextMenu(page, flacTrackOne)
    )
      .getByRole("menuitem", { name: /play next/i })
      .click();
    await (
      await openContextMenu(page, flacTrackTwo)
    )
      .getByRole("menuitem", { name: /play next/i })
      .click();

    await expect(playerBar).toContainText("First Song", { timeout: 10000 });

    const queuePanel = await openQueuePanel(page);
    const queueItems = queuePanel.locator('[data-testid="queue-item"]');

    await expect(queueItems.nth(0)).toContainText("First Song");
    await expect(queueItems.nth(1)).toContainText("FLAC Track Two");
    await expect(queueItems.nth(2)).toContainText("FLAC Track One");
  });
});
