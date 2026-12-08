import type {
  AlbumSortField,
  ArtistSortField,
  GenreSortField,
  PlaylistsSortField,
  SongSortField,
} from "@/lib/api/generated";
import type { SortConfig, SortDirection, SortField } from "@/lib/store/ui";

/**
 * Sort menus for every list. Fields are typed against the server's sort enums
 * (`src/api/common/sort_fields.rs`), so a menu can't offer a field the server
 * would ignore, and the label records are exhaustive, so a new server field
 * fails typechecking until it has a label.
 */
export interface SortOption<F extends SortField = SortField> {
  value: F;
  label: string;
}

const songSortLabels: Record<SongSortField, string> = {
  recommended: "Recommended",
  custom: "Playlist Order",
  trackNumber: "Track Number",
  name: "Title",
  artist: "Artist",
  album: "Album",
  year: "Year",
  genre: "Genre",
  dateAdded: "Date Added",
  addedToPlaylist: "Added to Playlist",
  playCount: "Play Count",
  playStarts: "Play Starts",
  listeningTime: "Listening Time",
  recentPlays: "Recent Plays (30 days)",
  recentListeningTime: "Recent Listening Time (30 days)",
  likes: "Likes",
  lastPlayed: "Last Played",
  duration: "Duration",
  bitRate: "Bit Rate",
  format: "Format",
  starred: "Favorited",
  rating: "Rating",
};

const albumSortLabels: Record<AlbumSortField, string> = {
  recommended: "Recommended",
  name: "Name",
  artist: "Artist",
  year: "Year",
  genre: "Genre",
  dateAdded: "Date Added",
  songCount: "Song Count",
  duration: "Duration",
  lastPlayed: "Last Played",
  starred: "Favorited",
};

const artistSortLabels: Record<ArtistSortField, string> = {
  recommended: "Recommended",
  name: "Name",
  albumCount: "Album Count",
  songCount: "Song Count",
  lastPlayed: "Last Played",
  starred: "Favorited",
};

const genreSortLabels: Record<GenreSortField, string> = {
  name: "Name",
  songCount: "Song Count",
  albumCount: "Album Count",
};

const playlistsSortLabels: Record<PlaylistsSortField, string> = {
  name: "Name",
  songCount: "Song Count",
  duration: "Duration",
  dateAdded: "Date Created",
};

function options<F extends SortField>(
  labels: Record<F, string>,
  fields: readonly F[],
  overrides: Partial<Record<F, string>> = {},
): SortOption<F>[] {
  return fields.map((value) => ({
    value,
    label: overrides[value] ?? labels[value],
  }));
}

/** Song fields every song list can sort by. */
const COMMON_SONG_FIELDS = [
  "name",
  "artist",
  "album",
  "year",
  "genre",
  "dateAdded",
  "playCount",
  "playStarts",
  "listeningTime",
  "recentPlays",
  "recentListeningTime",
  "likes",
  "lastPlayed",
  "duration",
  "bitRate",
  "format",
  "starred",
  "rating",
] as const satisfies readonly SongSortField[];

/** Library songs and favorite songs. */
export const LIBRARY_SONG_SORT_OPTIONS = options(songSortLabels, [
  "recommended",
  ...COMMON_SONG_FIELDS,
]);
/** History and genre detail: no order of their own. */
export const SONG_SORT_OPTIONS = options(songSortLabels, COMMON_SONG_FIELDS);
export const ALBUM_SONG_SORT_OPTIONS = options(songSortLabels, [
  "trackNumber",
  ...COMMON_SONG_FIELDS,
]);
/** "custom" on an artist groups songs by album (`artist_song_sort`). */
export const ARTIST_SONG_SORT_OPTIONS = options(
  songSortLabels,
  ["custom", ...COMMON_SONG_FIELDS],
  { custom: "Album Order" },
);
export const PLAYLIST_SONG_SORT_OPTIONS = options(songSortLabels, [
  "custom",
  ...COMMON_SONG_FIELDS.flatMap((field) =>
    field === "dateAdded" ? [field, "addedToPlaylist" as const] : [field],
  ),
]);
/** "custom" on a smart playlist is the order its rules define. */
export const SMART_PLAYLIST_SONG_SORT_OPTIONS = options(songSortLabels, [
  "custom",
  ...COMMON_SONG_FIELDS,
]);

export const ALBUM_SORT_OPTIONS = options(albumSortLabels, [
  "recommended",
  "name",
  "artist",
  "year",
  "genre",
  "dateAdded",
  "songCount",
  "duration",
  "lastPlayed",
  "starred",
]);
/**
 * Home album sections sort in memory without per-user data, so they can't
 * order by favorited or last played (`sort_albums` on the server).
 */
export const HOME_ALBUM_SORT_OPTIONS = ALBUM_SORT_OPTIONS.filter(
  (option) => option.value !== "starred" && option.value !== "lastPlayed",
);
export const ARTIST_SORT_OPTIONS = options(artistSortLabels, [
  "recommended",
  "name",
  "albumCount",
  "songCount",
  "lastPlayed",
  "starred",
]);
export const GENRE_SORT_OPTIONS = options(genreSortLabels, [
  "name",
  "songCount",
  "albumCount",
]);
export const PLAYLISTS_SORT_OPTIONS = options(playlistsSortLabels, [
  "name",
  "songCount",
  "duration",
  "dateAdded",
]);

/** Fields that read best biggest or newest first. */
const DESCENDING_FIELDS: ReadonlySet<string> = new Set<SortField | "size">([
  "dateAdded",
  "addedToPlaylist",
  "playCount",
  "playStarts",
  "listeningTime",
  "recentPlays",
  "recentListeningTime",
  "likes",
  "lastPlayed",
  "bitRate",
  "starred",
  "rating",
  "songCount",
  "albumCount",
  "size",
]);

/** The direction a field starts in when it's picked from a menu. */
export function defaultSortDirection(field: string): SortDirection {
  return DESCENDING_FIELDS.has(field) ? "desc" : "asc";
}

/**
 * The sort after picking `field` from a menu: the active field flips its
 * direction; another field starts in its default direction. Orders a list
 * has of its own (`custom`, `recommended`) have no direction.
 */
export function nextSortConfig(
  current: SortConfig,
  field: SortField,
): SortConfig {
  if (field === "custom" || field === "recommended") {
    return { field, direction: "asc" };
  }
  if (current.field === field) {
    return {
      field,
      direction: current.direction === "asc" ? "desc" : "asc",
    };
  }
  return { field, direction: defaultSortDirection(field) };
}

/** Whether a field has a direction worth showing in a menu. */
export function sortHasDirection(field: SortField): boolean {
  return field !== "custom" && field !== "recommended";
}

export function sortLabel(
  sortOptions: readonly SortOption[],
  field: SortField,
): string {
  return sortOptions.find((option) => option.value === field)?.label ?? field;
}
