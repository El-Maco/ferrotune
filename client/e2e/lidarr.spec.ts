/**
 * Lidarr integration UI tests.
 *
 * The backend integration is covered by Rust tests against a mock Lidarr. Here
 * we mock the Ferrotune Lidarr endpoints so the web UI can be exercised without
 * a real Lidarr instance.
 */
import { test, expect } from "./fixtures";
import type { Page, Route } from "@playwright/test";
import type { ServerInfo } from "./fixtures";

function basicAuth(server: ServerInfo): string {
  return `Basic ${Buffer.from(`${server.username}:${server.password}`).toString("base64")}`;
}

const STATUS = {
  enabled: true,
  configured: true,
  available: true,
  connected: true,
  version: "3.1.0",
  error: null,
  url: "http://lidarr:8686",
  hasApiKey: true,
  rootFolder: "/data/media/music",
  qualityProfileId: 1,
  metadataProfileId: 2,
  monitorNewItems: "none",
  addImportListExclusion: false,
  pathLidarrPrefix: "/lidarr-root",
  pathFerrotunePrefix: "/data",
};

const ARTIST = {
  foreignArtistId: "artist-mbid-1",
  artistName: "Test Artist",
  sortName: "Test Artist",
  disambiguation: null,
  artistType: "Group",
  overview: "A test artist",
  imageUrl: null,
  ended: false,
  lidarrId: 0,
  inLidarr: false,
  monitored: false,
  albumCount: 1,
  trackCount: 3,
  trackFileCount: 0,
  localArtistId: "ar-local-1",
  inLibrary: true,
  monitorNewItems: null,
};

const ALBUM = {
  foreignAlbumId: "album-mbid-1",
  title: "Test Album",
  albumType: "Album",
  secondaryTypes: [],
  releaseDate: "2020-01-01T00:00:00Z",
  year: 2020,
  artistName: "Test Artist",
  foreignArtistId: "artist-mbid-1",
  artistLidarrId: 0,
  lidarrId: 0,
  inLidarr: false,
  monitored: false,
  trackCount: 3,
  trackFileCount: 0,
  duration: 600000,
  localAlbumId: "al-local-1",
  localArtistId: "ar-local-1",
  inLibrary: true,
  imageUrl: null,
};

const MATCH_ALBUM = {
  matched: true,
  matchType: "path",
  state: "complete",
  lidarrArtistId: 42,
  lidarrAlbumId: 100,
  foreignArtistId: "artist-mbid-1",
  foreignAlbumId: "album-mbid-1",
  monitored: true,
  trackCount: 3,
  trackFileCount: 3,
  localSongCount: 3,
  localArtistId: "ar-local-1",
  localAlbumId: "al-local-1",
};

const MATCH_SONG = {
  ...MATCH_ALBUM,
  localSongCount: 1,
};

function previewFor(
  entityType: "artist" | "album" | "song",
  entityName: string,
  overrides: Record<string, unknown> = {},
) {
  return {
    entityType,
    id: `${entityType}-local-1`,
    entityName,
    matched: true,
    matchType: "path",
    state: "complete",
    lidarrArtistId: 42,
    lidarrAlbumId: 100,
    foreignArtistId: "artist-mbid-1",
    foreignAlbumId: "album-mbid-1",
    monitored: true,
    localSongCount: entityType === "song" ? 1 : 3,
    localSizeBytes: 80039,
    canRemoveFromLidarr: entityType !== "song",
    canDeleteFiles: true,
    fileDeletionBlockedReason: null,
    permanentDeleteAllowed: false,
    defaultAddImportListExclusion: false,
    albumMayBeReadded: entityType === "album",
    ...overrides,
  };
}

async function mockLidarrApi(page: Page) {
  await page.route("**/api/lidarr/status", (route: Route) =>
    route.fulfill({ json: STATUS }),
  );
  await page.route("**/api/lidarr/search**", (route: Route) =>
    route.fulfill({ json: { artists: [ARTIST], albums: [ALBUM] } }),
  );
  await page.route("**/api/lidarr/artists/artist-mbid-1", (route: Route) =>
    route.fulfill({ json: { artist: ARTIST, albums: [ALBUM] } }),
  );
  await page.route("**/api/lidarr/artists", (route: Route) =>
    route.fulfill({
      json: {
        artistId: 42,
        foreignArtistId: "artist-mbid-1",
        added: true,
        monitoredAlbums: 1,
        commandId: 9,
      },
    }),
  );
  await page.route("**/api/lidarr/albums/monitor", (route: Route) =>
    route.fulfill({ json: { success: true } }),
  );
  await page.route("**/api/lidarr/commands", (route: Route) =>
    route.fulfill({ json: { id: 9, status: "queued" } }),
  );
}

test.describe("Lidarr integration", () => {
  test("search tab shows missing-state results and adds a chosen release", async ({
    authenticatedPage: page,
  }) => {
    await mockLidarrApi(page);

    let addRequest: Record<string, unknown> | null = null;
    await page.route("**/api/lidarr/artists", async (route: Route) => {
      if (route.request().method() === "POST") {
        addRequest = route.request().postDataJSON();
      }
      await route.fulfill({
        json: {
          artistId: 42,
          foreignArtistId: "artist-mbid-1",
          added: true,
          monitoredAlbums: 1,
          commandId: 9,
        },
      });
    });

    await page.goto("/search?q=Test");
    await expect(page.getByRole("tab", { name: "Lidarr" })).toBeVisible();
    await page.getByRole("tab", { name: "Lidarr" }).click();

    await expect(
      page.getByText("Results from Lidarr's MusicBrainz catalog"),
    ).toBeVisible();
    await expect(page.getByText("In your library").first()).toBeVisible();
    await expect(page.getByText("Not in Lidarr").first()).toBeVisible();

    // Open the artist and monitor one specific release.
    await page
      .getByRole("button", { name: /Test Artist/ })
      .first()
      .click();
    await expect(page.getByRole("dialog")).toBeVisible();
    await expect(page.getByText("What should Lidarr monitor?")).toBeVisible();

    await page.getByLabel("Monitor Test Album").click();
    await expect(
      page.getByText("1 selected release will be monitored and searched."),
    ).toBeVisible();
    await page.getByRole("button", { name: "Add to Lidarr" }).click();

    await expect.poll(() => addRequest).not.toBeNull();
    expect(addRequest).toMatchObject({
      foreignArtistId: "artist-mbid-1",
      monitor: "none",
      albumsToMonitor: ["album-mbid-1"],
      searchForMissingAlbums: true,
    });
  });

  test("album result can be added as a single release", async ({
    authenticatedPage: page,
  }) => {
    await mockLidarrApi(page);

    let addRequest: Record<string, unknown> | null = null;
    await page.route("**/api/lidarr/artists", async (route: Route) => {
      addRequest = route.request().postDataJSON();
      await route.fulfill({
        json: {
          artistId: 42,
          foreignArtistId: "artist-mbid-1",
          added: true,
          monitoredAlbums: 1,
          commandId: 9,
        },
      });
    });

    await page.goto("/search?q=Test");
    await page.getByRole("tab", { name: "Lidarr" }).click();
    await page.getByRole("button", { name: "Add release" }).click();

    await expect.poll(() => addRequest).not.toBeNull();
    expect(addRequest).toMatchObject({
      monitor: "none",
      albumsToMonitor: ["album-mbid-1"],
      searchForMissingAlbums: true,
    });
  });

  test("album removal dialog defaults to Lidarr + recycle bin", async ({
    authenticatedPage: page,
    server,
  }) => {
    await mockLidarrApi(page);
    await page.route("**/api/lidarr/match**", (route: Route) =>
      route.fulfill({ json: MATCH_ALBUM }),
    );
    await page.route("**/api/lidarr/removal-preview**", (route: Route) =>
      route.fulfill({ json: previewFor("album", "Test Album") }),
    );

    let removalRequest: Record<string, unknown> | null = null;
    await page.route("**/api/lidarr/remove", async (route: Route) => {
      removalRequest = route.request().postDataJSON();
      await route.fulfill({
        json: {
          success: true,
          lidarrRemoved: true,
          recycledSongs: 3,
          permanentlyDeletedSongs: 0,
          errors: [],
          message: "Removed from Lidarr · moved 3 songs to the recycle bin",
        },
      });
    });

    const search = await page.request.get(
      `${server.url}/api/search?query=Test%20Album&artistCount=0&albumCount=5&songCount=0`,
      { headers: { Authorization: basicAuth(server) } },
    );
    const albumId = (await search.json()).searchResult.album[0].id as string;

    await page.goto(`/library/albums/details?id=${albumId}`);
    await page.getByRole("button", { name: "More options" }).first().click();
    await page.getByRole("menuitem", { name: /remove from lidarr/i }).click();

    const dialog = page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    await expect(
      dialog.getByRole("heading", { name: /remove album/i }),
    ).toBeVisible();
    await expect(dialog.getByLabel("Remove from Lidarr")).toBeChecked();
    await expect(dialog.getByLabel("Delete files from disk")).toBeChecked();
    await expect(dialog.getByText("3 tracks · 78.2 KB")).toBeVisible();
    await expect(dialog.getByText("Lidarr may re-add the album")).toBeVisible();

    // Unchecking removal hides the file action so Lidarr cannot re-download.
    await dialog.getByLabel("Remove from Lidarr").click();
    await expect(dialog.getByLabel("Delete files from disk")).toHaveCount(0);
    await dialog.getByLabel("Remove from Lidarr").click();
    await expect(dialog.getByLabel("Delete files from disk")).toBeChecked();

    await dialog.getByRole("button", { name: "Remove album" }).click();

    await expect.poll(() => removalRequest).not.toBeNull();
    expect(removalRequest).toMatchObject({
      entityType: "album",
      id: albumId,
      removeFromLidarr: true,
      fileAction: "recycle",
      addImportListExclusion: false,
      unmonitorAlbum: false,
    });
  });

  test("track removal defaults to recycle bin and unmonitors the album", async ({
    authenticatedPage: page,
    server,
  }) => {
    await mockLidarrApi(page);
    await page.route("**/api/lidarr/match**", (route: Route) =>
      route.fulfill({ json: MATCH_SONG }),
    );
    await page.route("**/api/lidarr/removal-preview**", (route: Route) =>
      route.fulfill({ json: previewFor("song", "First Song") }),
    );

    let removalRequest: Record<string, unknown> | null = null;
    await page.route("**/api/lidarr/remove", async (route: Route) => {
      removalRequest = route.request().postDataJSON();
      await route.fulfill({
        json: {
          success: true,
          lidarrRemoved: false,
          recycledSongs: 1,
          permanentlyDeletedSongs: 0,
          errors: [],
          message: "moved 1 song to the recycle bin",
        },
      });
    });

    const search = await page.request.get(
      `${server.url}/api/search?query=Test%20Album&artistCount=0&albumCount=5&songCount=0`,
      { headers: { Authorization: basicAuth(server) } },
    );
    const albumId = (await search.json()).searchResult.album[0].id as string;

    await page.goto(`/library/albums/details?id=${albumId}`);
    const row = page.locator('[data-testid="song-row"]').first();
    await expect(row).toBeVisible();
    await row.click({ button: "right" });
    await page.getByRole("menuitem", { name: /delete track file/i }).click();

    const dialog = page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    await expect(
      dialog.getByRole("heading", { name: /delete track file/i }),
    ).toBeVisible();
    await expect(
      dialog.getByLabel("Also unmonitor this album in Lidarr"),
    ).toBeChecked();

    await dialog.getByRole("button", { name: "Delete track file" }).click();

    await expect.poll(() => removalRequest).not.toBeNull();
    expect(removalRequest).toMatchObject({
      entityType: "song",
      removeFromLidarr: false,
      fileAction: "recycle",
      unmonitorAlbum: true,
    });
  });
});
