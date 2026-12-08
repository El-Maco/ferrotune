import { useEffect, useRef, useState } from "react";
import { Navigate, useParams, useSearchParams, Link } from "react-router-dom";
import { useAtom, useAtomValue, useSetAtom } from "jotai";
import { useInfiniteQuery } from "@tanstack/react-query";
import {
  AudioLines,
  Clock,
  Disc,
  Heart,
  HeartPlus,
  History,
  ListMusic,
  Play,
  Radio,
  Sparkles,
  TrendingUp,
  type LucideIcon,
} from "lucide-react";
import { useAuth } from "@/lib/hooks/use-auth";
import { useDebounce } from "@/lib/hooks/use-debounce";
import { useIsMounted } from "@/lib/hooks/use-is-mounted";
import { getClient } from "@/lib/api/client";
import { homeSectionsAtom } from "@/lib/store/ui";
import { startQueueAtom, type QueueSourceType } from "@/lib/store/server-queue";
import {
  DEFAULT_MOST_PLAYED_RECENTLY_DAYS,
  getHomeSectionHref,
  getMostPlayedRecentlyDays,
  getMostPlayedRecentlyFilters,
  normalizeHomeSections,
} from "@/lib/utils/home-sections";
import { getContinueListeningSourceDetails } from "@/lib/utils/continue-listening";
import {
  getPlaylistDetailsHref,
  getQueueSourceHref,
} from "@/lib/utils/source-links";
import { formatCount, formatDate, formatDuration } from "@/lib/utils/format";
import { DetailHeader } from "@/components/shared/detail-header";
import { ActionBar } from "@/components/shared/action-bar";
import { EmptyFilterState, EmptyState } from "@/components/shared/empty-state";
import { MediaRow, MediaRowSkeleton } from "@/components/shared/media-row";
import { VirtualizedList } from "@/components/shared/virtualized-grid";
import { AlbumCardCompact } from "@/components/browse/album-card";
import {
  SongRow,
  SongRowSkeleton,
  type QueueSource,
} from "@/components/browse/song-row";
import {
  AlbumListHeader,
  SongListHeader,
} from "@/components/shared/song-list-header";
import { SongListToolbar } from "@/components/shared/song-list-toolbar";
import { MediaListToolbar } from "@/components/shared/media-list-toolbar";
import { useKeyedSort } from "@/lib/hooks/use-keyed-sort";
import {
  HOME_ALBUM_SORT_OPTIONS,
  SONG_SORT_OPTIONS,
  type SortOption,
} from "@/lib/sorting";
import type { Album, Song } from "@/lib/api/types";
import type { ContinueListeningEntry } from "@/lib/api/generated/ContinueListeningEntry";
import {
  homeAlbumColumnVisibilityAtom,
  homeSongColumnVisibilityAtom,
  homeSectionSortsAtom,
  type SortConfig,
  type SortField,
} from "@/lib/store/ui";

const PAGE_SIZE = 50;
const LIST_VIEW = "list";

type ContinueListeningSourceItem = NonNullable<
  ContinueListeningEntry["source"]
>;

function getContinueListeningSourceIcon(
  sourceType: string,
  sourceId?: string | null,
): LucideIcon | null {
  switch (sourceType) {
    case "albumList":
      switch (sourceId) {
        case "random":
          return Sparkles;
        case "newest":
        case "recent":
          return Clock;
        case "starred":
          return Heart;
        case "frequent":
        case "highest":
          return TrendingUp;
        default:
          return ListMusic;
      }
    case "favorites":
      return Heart;
    case "history":
      return Clock;
    case "songRadio":
      return Radio;
    case "forgottenFavorites":
      return History;
    case "mostPlayedRecently":
      return TrendingUp;
    case "mostLiked":
      return HeartPlus;
    case "similarTracks":
      return AudioLines;
    default:
      return null;
  }
}

const continueListeningSortOptions: SortOption[] = [
  { value: "lastPlayed", label: "Last Played" },
  { value: "name", label: "Name" },
];

/**
 * The sorts forgotten favorites take (`ForgottenFavoriteSort` on the server);
 * "recommended" is the section's seeded shuffle.
 */
const FORGOTTEN_FAVORITES_SORT_FIELDS: ReadonlySet<SortField> =
  new Set<SortField>([
    "name",
    "artist",
    "album",
    "year",
    "duration",
    "dateAdded",
    "playCount",
    "lastPlayed",
  ]);

function songSectionSortOptions(
  queueSourceType: string,
): readonly SortOption[] {
  if (queueSourceType === "forgottenFavorites") {
    return [
      { value: "recommended", label: "Shuffled" },
      ...SONG_SORT_OPTIONS.filter((option) =>
        FORGOTTEN_FAVORITES_SORT_FIELDS.has(option.value),
      ),
    ];
  }
  return SONG_SORT_OPTIONS;
}

type HomeSectionConfig =
  | {
      id: string;
      kind: "continueListening";
      title: string;
      label: string;
      emptyTitle: string;
      icon: LucideIcon;
      iconClassName: string;
      gradientColor: string;
      queueSourceType: "continueListening";
      queueSourceName: string;
    }
  | {
      id: string;
      kind: "song";
      title: string;
      label: string;
      emptyTitle: string;
      icon: LucideIcon;
      iconClassName: string;
      gradientColor: string;
      queueSourceType:
        | "forgottenFavorites"
        | "mostPlayedRecently"
        | "mostLiked"
        | "similarTracks";
      queueSourceName: string;
    }
  | {
      id: string;
      kind: "album";
      title: string;
      label: string;
      emptyTitle: string;
      icon: LucideIcon;
      iconClassName: string;
      gradientColor: string;
      albumListType: "newest" | "random";
      queueSourceName: string;
    };

function getHomeSectionConfig(
  sectionId: string | undefined,
): HomeSectionConfig | null {
  switch (sectionId) {
    case "continue-listening":
      return {
        id: sectionId,
        kind: "continueListening",
        title: "Continue Listening",
        label: "Home",
        emptyTitle: "No recently played items",
        icon: Play,
        iconClassName: "bg-linear-to-br from-emerald-500 to-cyan-700",
        gradientColor: "rgba(16,185,129,0.22)",
        queueSourceType: "continueListening",
        queueSourceName: "Continue Listening",
      };
    case "most-played-recently":
      return {
        id: sectionId,
        kind: "song",
        title: "Most Played Recently",
        label: "Home",
        emptyTitle: "No recently played songs",
        icon: TrendingUp,
        iconClassName: "bg-linear-to-br from-rose-500 to-amber-600",
        gradientColor: "rgba(244,63,94,0.2)",
        queueSourceType: "mostPlayedRecently",
        queueSourceName: "Most Played Recently",
      };
    case "most-liked":
      return {
        id: sectionId,
        kind: "song",
        title: "Most Liked",
        label: "Home",
        emptyTitle: "No liked songs yet",
        icon: HeartPlus,
        iconClassName: "bg-linear-to-br from-red-500 to-pink-700",
        gradientColor: "rgba(239,68,68,0.2)",
        queueSourceType: "mostLiked",
        queueSourceName: "Most Liked",
      };
    case "recently-added":
      return {
        id: sectionId,
        kind: "album",
        title: "Recently Added",
        label: "Home",
        emptyTitle: "No recently added albums",
        icon: Clock,
        iconClassName: "bg-linear-to-br from-sky-500 to-blue-700",
        gradientColor: "rgba(14,165,233,0.2)",
        albumListType: "newest",
        queueSourceName: "Recently Added",
      };
    case "forgotten-favorites":
      return {
        id: sectionId,
        kind: "song",
        title: "Forgotten Favorites",
        label: "Home",
        emptyTitle: "No forgotten favorites",
        icon: History,
        iconClassName: "bg-linear-to-br from-amber-500 to-teal-700",
        gradientColor: "rgba(245,158,11,0.2)",
        queueSourceType: "forgottenFavorites",
        queueSourceName: "Forgotten Favorites",
      };
    case "discover":
      return {
        id: sectionId,
        kind: "album",
        title: "Discover Something New",
        label: "Home",
        emptyTitle: "No discovery albums found",
        icon: Sparkles,
        iconClassName: "bg-linear-to-br from-violet-500 to-fuchsia-700",
        gradientColor: "rgba(139,92,246,0.2)",
        albumListType: "random",
        queueSourceName: "Discover",
      };
    case "similar-tracks":
      return {
        id: sectionId,
        kind: "song",
        title: "Similar To What You've Heard",
        label: "Home",
        emptyTitle: "No similar tracks found",
        icon: AudioLines,
        iconClassName: "bg-linear-to-br from-emerald-500 to-cyan-700",
        gradientColor: "rgba(16,185,129,0.2)",
        queueSourceType: "similarTracks",
        queueSourceName: "Similar Tracks",
      };
    default:
      return null;
  }
}

function getDefaultSortConfig(section: HomeSectionConfig | null): SortConfig {
  if (!section) {
    return { field: "lastPlayed", direction: "desc" };
  }

  if (section.kind === "continueListening") {
    return { field: "lastPlayed", direction: "desc" };
  }

  if (section.kind === "song") {
    return section.queueSourceType === "mostLiked"
      ? { field: "likes", direction: "desc" }
      : { field: "playCount", direction: "desc" };
  }

  if (section.albumListType === "random") {
    return { field: "recommended", direction: "desc" };
  }

  return { field: "dateAdded", direction: "desc" };
}

function getFilterParam(filter: string) {
  const trimmed = filter.trim();
  return trimmed.length > 0 ? trimmed : undefined;
}

function getSortParam(sortConfig: SortConfig) {
  return {
    sort: sortConfig.field,
    sortDir: sortConfig.direction,
  };
}

function getQueueFilters(
  filter: string,
  extraFilters?: Record<string, unknown>,
) {
  const filterParam = getFilterParam(filter);
  if (!filterParam) return extraFilters;
  return {
    ...extraFilters,
    filter: filterParam,
  };
}

function getPositiveNumberParam(
  params: URLSearchParams,
  key: string,
  fallback: number,
) {
  const value = Number(params.get(key));
  return Number.isFinite(value) && value > 0 ? value : fallback;
}

function getOptionalNonNegativeNumberParam(
  params: URLSearchParams,
  key: string,
): number | undefined {
  const rawValue = params.get(key);
  if (rawValue === null) return undefined;
  const value = Number(rawValue);
  return Number.isFinite(value) && value >= 0 ? value : undefined;
}

function getNextOffsetPageParam(lastPage: {
  nextOffset: number;
  pageSize: number;
  total?: number | null;
  count: number;
}) {
  if (lastPage.total == null) {
    return lastPage.count >= lastPage.pageSize
      ? lastPage.nextOffset
      : undefined;
  }

  return lastPage.nextOffset < lastPage.total ? lastPage.nextOffset : undefined;
}

function getEntryKey(entry: ContinueListeningEntry) {
  if (
    (entry.type === "playlist" || entry.type === "smartPlaylist") &&
    entry.playlist
  ) {
    return `${entry.type}-${entry.playlist.id}`;
  }
  if (entry.source) return `${entry.source.sourceType}-${entry.source.id}`;
  return `album-${entry.album?.id ?? entry.lastPlayed}`;
}

function ContinueListeningRow({
  entry,
  index,
  onPlayAlbum,
  onPlayPlaylist,
  onPlaySource,
  forgottenFavoritesHref,
}: {
  entry: ContinueListeningEntry;
  index: number;
  onPlayAlbum: (album: Album) => void;
  onPlayPlaylist: (playlist: {
    id: string;
    name: string;
    playlistType: string;
  }) => void;
  onPlaySource: (source: ContinueListeningSourceItem) => void;
  forgottenFavoritesHref?: string;
}) {
  if (entry.album) {
    const album = entry.album;
    const coverArtUrl =
      album.coverArt && !album.coverArtData
        ? getClient()?.getCoverArtUrl(album.coverArt, "small")
        : undefined;

    return (
      <MediaRow
        coverArt={coverArtUrl}
        coverArtData={album.coverArtData}
        title={album.name}
        titleIcon={<Disc className="w-4 h-4 shrink-0 text-muted-foreground" />}
        subtitleContent={
          <Link
            to={`/library/artists/details?id=${album.artistId}`}
            className="hover:underline hover:text-foreground"
            onClick={(event) => event.stopPropagation()}
          >
            {album.artist}
          </Link>
        }
        href={`/library/albums/details?id=${album.id}`}
        colorSeed={album.name}
        coverType="album"
        index={index}
        onPlay={() => onPlayAlbum(album)}
        onDoubleClick={() => onPlayAlbum(album)}
        rightContent={
          <span className="hidden sm:block text-sm text-muted-foreground w-24 text-right shrink-0">
            {formatDate(entry.lastPlayed)}
          </span>
        }
      />
    );
  }

  if (
    (entry.type === "playlist" || entry.type === "smartPlaylist") &&
    entry.playlist
  ) {
    const playlist = entry.playlist;
    const isSmartPlaylist = playlist.playlistType === "smartPlaylist";
    const coverArtUrl = playlist.coverArt
      ? getClient()?.getCoverArtUrl(playlist.coverArt, "small")
      : undefined;
    const PlaylistIcon = isSmartPlaylist ? Sparkles : ListMusic;

    return (
      <MediaRow
        coverArt={coverArtUrl}
        title={playlist.name}
        titleIcon={
          <PlaylistIcon className="w-4 h-4 shrink-0 text-muted-foreground" />
        }
        subtitleContent={
          <span>
            {playlist.songCount === null || playlist.duration === null
              ? "Dynamic playlist"
              : `${formatCount(playlist.songCount, "song")} • ${formatDuration(playlist.duration)}`}
          </span>
        }
        href={getPlaylistDetailsHref(playlist.playlistType, playlist.id)}
        colorSeed={playlist.name}
        coverType={isSmartPlaylist ? "smartPlaylist" : "playlist"}
        index={index}
        onPlay={() => onPlayPlaylist(playlist)}
        onDoubleClick={() => onPlayPlaylist(playlist)}
        rightContent={
          <span className="hidden sm:block text-sm text-muted-foreground w-24 text-right shrink-0">
            {formatDate(entry.lastPlayed)}
          </span>
        }
      />
    );
  }

  if (entry.source) {
    const source = entry.source;
    const details = getContinueListeningSourceDetails(
      source.sourceType,
      source.id,
    );
    if (!details) {
      return null;
    }

    const SourceIcon = getContinueListeningSourceIcon(
      details.queueSourceType,
      source.id,
    );
    if (!SourceIcon) {
      return null;
    }

    const href =
      details.queueSourceType === "forgottenFavorites" && forgottenFavoritesHref
        ? forgottenFavoritesHref
        : getQueueSourceHref({
            type: details.queueSourceType,
            id: source.id,
            name: source.name,
          });
    const coverArtUrl = source.coverArt
      ? getClient()?.getCoverArtUrl(source.coverArt, "small")
      : undefined;

    return (
      <MediaRow
        coverArt={coverArtUrl}
        title={source.name}
        titleIcon={
          <SourceIcon className="w-4 h-4 shrink-0 text-muted-foreground" />
        }
        subtitle={details.subtitle}
        href={href ?? undefined}
        colorSeed={source.name}
        coverType={details.coverType}
        index={index}
        onPlay={() => onPlaySource(source)}
        onDoubleClick={() => onPlaySource(source)}
        rightContent={
          <span className="hidden sm:block text-sm text-muted-foreground w-24 text-right shrink-0">
            {formatDate(entry.lastPlayed)}
          </span>
        }
      />
    );
  }

  return null;
}

export default function HomeSectionPage() {
  const { sectionId } = useParams();
  const [searchParams] = useSearchParams();
  const homeSections = useAtomValue(homeSectionsAtom);
  const section = getHomeSectionConfig(sectionId);
  const forgottenFavoritesSection = normalizeHomeSections(homeSections).find(
    (homeSection) => homeSection.kind === "forgottenFavorites",
  );
  const forgottenFavoritesHref = forgottenFavoritesSection
    ? getHomeSectionHref(forgottenFavoritesSection)
    : undefined;
  const configuredMostPlayedRecentlyFilters = getMostPlayedRecentlyFilters(
    getMostPlayedRecentlyDays(
      normalizeHomeSections(homeSections).find(
        (homeSection) => homeSection.kind === "mostPlayedRecently",
      ),
    ),
  );
  const { isReady, isLoading: authLoading } = useAuth({
    redirectToLogin: true,
  });
  const isMounted = useIsMounted();
  const startQueue = useSetAtom(startQueueAtom);
  const [songColumnVisibility, setSongColumnVisibility] = useAtom(
    homeSongColumnVisibilityAtom,
  );
  const [albumColumnVisibility, setAlbumColumnVisibility] = useAtom(
    homeAlbumColumnVisibilityAtom,
  );
  const [filter, setFilter] = useState("");
  const [sortConfig, setSortConfig] = useKeyedSort(
    homeSectionSortsAtom,
    section?.id,
    getDefaultSortConfig(section),
  );
  const mostPlayedRecentlyDays = getPositiveNumberParam(
    searchParams,
    "days",
    DEFAULT_MOST_PLAYED_RECENTLY_DAYS,
  );
  const linkedSeed = getOptionalNonNegativeNumberParam(searchParams, "seed");
  const linkedSimilarCount = getOptionalNonNegativeNumberParam(
    searchParams,
    "count",
  );
  const linkedSimilarExcludeRecentDays = getOptionalNonNegativeNumberParam(
    searchParams,
    "excludeRecentDays",
  );
  const linkedSimilarSeedSongId = searchParams.get("seedSongId") || undefined;
  const debouncedFilter = useDebounce(filter, 300);
  const seedRef = useRef<number | undefined>(linkedSeed);
  const similarTracksSeedRef = useRef<number | undefined>(undefined);
  const [fallbackSimilarTracksRequestSeed] = useState(() =>
    Math.floor(Math.random() * Number.MAX_SAFE_INTEGER),
  );
  const similarTracksRequestSeed =
    linkedSeed ?? fallbackSimilarTracksRequestSeed;
  const similarTracksCountRef = useRef<number>(linkedSimilarCount ?? 50);
  const similarTracksExcludeRef = useRef<number>(
    linkedSimilarExcludeRecentDays ?? 7,
  );
  // Resolved seed song ID returned by the discovery API on the first fetch.
  // Forwarded back when materializing playback queues so the rendered list
  // matches even if the user's most-recent scrobble has changed since.
  const similarTracksSeedSongIdRef = useRef<string | null>(
    linkedSimilarSeedSongId ?? null,
  );
  const mostPlayedFiltersRef = useRef(
    getMostPlayedRecentlyFilters(mostPlayedRecentlyDays),
  );

  useEffect(() => {
    seedRef.current = linkedSeed;
    similarTracksSeedRef.current = linkedSeed;
    similarTracksCountRef.current = linkedSimilarCount ?? 50;
    similarTracksExcludeRef.current = linkedSimilarExcludeRecentDays ?? 7;
    similarTracksSeedSongIdRef.current = linkedSimilarSeedSongId ?? null;
    mostPlayedFiltersRef.current = getMostPlayedRecentlyFilters(
      mostPlayedRecentlyDays,
    );
    setFilter("");
  }, [
    sectionId,
    mostPlayedRecentlyDays,
    linkedSeed,
    linkedSimilarCount,
    linkedSimilarExcludeRecentDays,
    linkedSimilarSeedSongId,
  ]);

  const query = useInfiniteQuery({
    queryKey: [
      "home-section",
      section?.id,
      debouncedFilter,
      sortConfig.field,
      sortConfig.direction,
      mostPlayedRecentlyDays,
      similarTracksRequestSeed,
      linkedSimilarCount,
      linkedSimilarExcludeRecentDays,
      linkedSimilarSeedSongId,
    ],
    queryFn: async ({ pageParam }) => {
      if (!section) {
        return {
          entries: [] as ContinueListeningEntry[],
          songs: [] as Song[],
          albums: [] as Album[],
          total: 0,
          count: 0,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
        };
      }

      const client = getClient();
      if (!client) throw new Error("Not connected");
      const filterParam = getFilterParam(debouncedFilter);
      const sortParam = getSortParam(sortConfig);

      if (section.kind === "continueListening") {
        const response = await client.getContinueListening({
          size: PAGE_SIZE,
          offset: pageParam,
          inlineImages: "small",
          filter: filterParam,
          ...sortParam,
        });
        return {
          entries: response.entries,
          songs: [] as Song[],
          albums: [] as Album[],
          total: response.total,
          count: response.entries.length,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
        };
      }

      if (
        section.kind === "song" &&
        section.queueSourceType === "mostPlayedRecently"
      ) {
        const response = await client.getMostPlayedRecently({
          size: PAGE_SIZE,
          offset: pageParam,
          inlineImages: "small",
          ...mostPlayedFiltersRef.current,
          filter: filterParam,
          ...sortParam,
        });
        return {
          entries: [] as ContinueListeningEntry[],
          songs: response.song ?? [],
          albums: [] as Album[],
          total: response.total,
          count: response.song.length,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
        };
      }

      if (section.kind === "song" && section.queueSourceType === "mostLiked") {
        const response = await client.getMostLiked({
          size: PAGE_SIZE,
          offset: pageParam,
          inlineImages: "small",
          filter: filterParam,
          ...sortParam,
        });
        return {
          entries: [] as ContinueListeningEntry[],
          songs: response.song ?? [],
          albums: [] as Album[],
          total: response.total,
          count: response.song.length,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
        };
      }

      if (
        section.kind === "song" &&
        section.queueSourceType === "forgottenFavorites"
      ) {
        const response = await client.getForgottenFavorites({
          size: PAGE_SIZE,
          offset: pageParam,
          inlineImages: "small",
          seed: seedRef.current,
          filter: filterParam,
          ...sortParam,
        });
        seedRef.current = response.seed;
        return {
          entries: [] as ContinueListeningEntry[],
          songs: response.song ?? [],
          albums: [] as Album[],
          total: response.total,
          count: response.song.length,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
        };
      }

      if (
        section.kind === "song" &&
        section.queueSourceType === "similarTracks"
      ) {
        const response = await client.getDiscoverySimilarSongs({
          size: PAGE_SIZE,
          offset: pageParam,
          inlineImages: "small",
          seed: similarTracksRequestSeed,
          count: linkedSimilarCount,
          excludeRecentDays: linkedSimilarExcludeRecentDays,
          seedSongId: linkedSimilarSeedSongId,
          // Background section prefetch: a seed without bliss analysis is a
          // normal condition, not something to interrupt the user with.
          silent: true,
        });
        similarTracksSeedRef.current = response.seed;
        similarTracksCountRef.current = response.count;
        similarTracksExcludeRef.current = response.excludeRecentDays;
        similarTracksSeedSongIdRef.current = response.seedSongId ?? null;
        return {
          entries: [] as ContinueListeningEntry[],
          songs: response.song ?? [],
          albums: [] as Album[],
          total: response.total,
          count: response.song.length,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
          seed: response.seed,
          responseCount: response.count,
          responseExclude: response.excludeRecentDays,
        };
      }

      if (section.kind === "album") {
        const response = await client.getAlbumList2({
          type: section.albumListType,
          size: PAGE_SIZE,
          offset: pageParam,
          inlineImages: "small",
          filter: filterParam,
          ...sortParam,
          seed:
            section.albumListType === "random" ? seedRef.current : undefined,
        });
        seedRef.current = response.albumList2.seed;
        const albums = response.albumList2.album ?? [];
        return {
          entries: [] as ContinueListeningEntry[],
          songs: [] as Song[],
          albums,
          total: response.albumList2.total,
          count: albums.length,
          nextOffset: pageParam + PAGE_SIZE,
          pageSize: PAGE_SIZE,
        };
      }

      return {
        entries: [] as ContinueListeningEntry[],
        songs: [] as Song[],
        albums: [] as Album[],
        total: 0,
        count: 0,
        nextOffset: pageParam + PAGE_SIZE,
        pageSize: PAGE_SIZE,
      };
    },
    initialPageParam: 0,
    getNextPageParam: getNextOffsetPageParam,
    enabled: isReady && section !== null,
  });

  if (!section) {
    return <Navigate to="/" replace />;
  }

  const entries = query.data?.pages.flatMap((page) => page.entries) ?? [];
  const songs = query.data?.pages.flatMap((page) => page.songs) ?? [];
  const albums = query.data?.pages.flatMap((page) => page.albums) ?? [];
  const loadedCount = entries.length + songs.length + albums.length;
  const totalCount = query.data?.pages[0]?.total ?? loadedCount;
  const isLoading = authLoading || query.isLoading;
  const hasItems = loadedCount > 0 || totalCount > 0;
  const hasFilter = getFilterParam(debouncedFilter) !== undefined;
  const subtitle = !isLoading
    ? formatCount(
        totalCount,
        section.kind === "album"
          ? "album"
          : section.kind === "song"
            ? "song"
            : "item",
      )
    : undefined;

  const playAll = (shuffle: boolean) => {
    const queueSort = {
      field: sortConfig.field,
      direction: sortConfig.direction,
    };

    if (section.kind === "album") {
      const seedFilters =
        section.albumListType === "random" && seedRef.current !== undefined
          ? { seed: seedRef.current }
          : undefined;
      startQueue({
        sourceType: "albumList",
        sourceId: section.albumListType,
        sourceName: section.queueSourceName,
        startIndex: 0,
        shuffle,
        filters: getQueueFilters(debouncedFilter, seedFilters),
        sort: queueSort,
      });
      return;
    }

    if (section.kind === "song") {
      const sectionFilters =
        section.queueSourceType === "mostLiked"
          ? undefined
          : section.queueSourceType === "mostPlayedRecently"
            ? mostPlayedFiltersRef.current
            : section.queueSourceType === "similarTracks"
              ? {
                  seed: similarTracksSeedRef.current,
                  count: similarTracksCountRef.current,
                  excludeRecentDays: similarTracksExcludeRef.current,
                  seedSongId: similarTracksSeedSongIdRef.current ?? undefined,
                }
              : seedRef.current !== undefined
                ? { seed: seedRef.current }
                : undefined;
      startQueue({
        sourceType: section.queueSourceType,
        sourceName: section.queueSourceName,
        startIndex: 0,
        shuffle,
        filters: getQueueFilters(debouncedFilter, sectionFilters),
        sort: queueSort,
      });
      return;
    }

    startQueue({
      sourceType: section.queueSourceType,
      sourceName: section.queueSourceName,
      startIndex: 0,
      shuffle,
      filters: getQueueFilters(debouncedFilter),
      sort: queueSort,
    });
  };

  const handlePlayAlbum = (album: Album) => {
    startQueue({
      sourceType: "album",
      sourceId: album.id,
      sourceName: album.name,
      startIndex: 0,
      shuffle: false,
    });
  };

  const handlePlayAlbumById = (id: string) => {
    const album = albums.find((item) => item.id === id);
    if (album) {
      handlePlayAlbum(album);
    }
  };

  const handlePlayPlaylist = (playlist: {
    id: string;
    name: string;
    playlistType: string;
  }) => {
    const sourceType: QueueSourceType =
      playlist.playlistType === "smartPlaylist" ? "smartPlaylist" : "playlist";
    startQueue({
      sourceType,
      sourceId: playlist.id,
      sourceName: playlist.name,
      startIndex: 0,
      shuffle: false,
    });
  };

  const handlePlaySource = (source: ContinueListeningSourceItem) => {
    const details = getContinueListeningSourceDetails(
      source.sourceType,
      source.id,
    );
    if (!details) {
      return;
    }

    const filters =
      details.queueSourceType === "mostPlayedRecently"
        ? configuredMostPlayedRecentlyFilters
        : details.filters;

    startQueue({
      sourceType: details.queueSourceType,
      sourceId: source.id,
      sourceName: source.name,
      startIndex: 0,
      shuffle: false,
      filters,
    });
  };

  const songQueueSource: QueueSource | undefined =
    section.kind === "song"
      ? {
          type: section.queueSourceType,
          name: section.queueSourceName,
          filters: getQueueFilters(
            debouncedFilter,
            section.queueSourceType === "mostLiked"
              ? undefined
              : section.queueSourceType === "mostPlayedRecently"
                ? mostPlayedFiltersRef.current
                : section.queueSourceType === "similarTracks"
                  ? {
                      seed: similarTracksSeedRef.current,
                      count: similarTracksCountRef.current,
                      excludeRecentDays: similarTracksExcludeRef.current,
                      seedSongId:
                        similarTracksSeedSongIdRef.current ?? undefined,
                    }
                  : seedRef.current !== undefined
                    ? { seed: seedRef.current }
                    : undefined,
          ),
          sort: {
            field: sortConfig.field,
            direction: sortConfig.direction,
          },
        }
      : undefined;

  const toolbar =
    section.kind === "song" ? (
      <SongListToolbar
        filter={filter}
        onFilterChange={setFilter}
        filterPlaceholder={`Filter ${section.title.toLowerCase()}...`}
        sortConfig={sortConfig}
        onSortChange={setSortConfig}
        sortOptions={songSectionSortOptions(section.queueSourceType)}
        defaultSort={getDefaultSortConfig(section)}
        // Similar tracks keep the similarity order the server computed
        showSort={section.queueSourceType !== "similarTracks"}
        columnVisibility={songColumnVisibility}
        onColumnVisibilityChange={setSongColumnVisibility}
      />
    ) : section.kind === "album" ? (
      <MediaListToolbar
        filter={filter}
        onFilterChange={setFilter}
        filterPlaceholder={`Filter ${section.title.toLowerCase()}...`}
        sortConfig={sortConfig}
        onSortChange={setSortConfig}
        viewMode={LIST_VIEW}
        onViewModeChange={() => undefined}
        mediaType="album"
        columnVisibility={albumColumnVisibility}
        onColumnVisibilityChange={(visibility) => {
          if ("artist" in visibility) {
            setAlbumColumnVisibility(visibility);
          }
        }}
        showViewMode={false}
        sortOptions={HOME_ALBUM_SORT_OPTIONS.filter(
          (option) =>
            option.value !== "recommended" ||
            section.albumListType === "random",
        )}
      />
    ) : (
      <SongListToolbar
        filter={filter}
        onFilterChange={setFilter}
        filterPlaceholder="Filter continue listening..."
        sortConfig={sortConfig}
        onSortChange={setSortConfig}
        sortOptions={continueListeningSortOptions}
        defaultSort={getDefaultSortConfig(section)}
      />
    );

  if (!isMounted || authLoading) {
    return (
      <div className="min-h-dvh">
        <DetailHeader
          icon={section.icon}
          iconClassName={section.iconClassName}
          gradientColor={section.gradientColor}
          label={section.label}
          title={section.title}
          isLoading
        />
        <ActionBar disablePlay />
        <div className="px-4 lg:px-6 py-4">
          {Array.from({ length: 10 }).map((_, index) => (
            <MediaRowSkeleton key={index} showIndex showRightContent />
          ))}
        </div>
      </div>
    );
  }

  return (
    <div className="min-h-dvh">
      <DetailHeader
        icon={section.icon}
        iconClassName={section.iconClassName}
        gradientColor={section.gradientColor}
        label={section.label}
        title={section.title}
        subtitle={subtitle}
      />

      <ActionBar
        onPlayAll={() => playAll(false)}
        onShuffle={() => playAll(true)}
        disablePlay={isLoading || !hasItems}
        toolbar={toolbar}
      />

      <div className="px-4 lg:px-6 py-4">
        {section.kind === "continueListening" && hasItems ? (
          <>
            <div className="sticky top-18 z-10 bg-background/95 backdrop-blur-sm border-b border-border flex items-center gap-4 px-4 pr-6 py-2 h-8 border-l-2 border-l-transparent">
              <div className="w-8 text-center shrink-0 text-xs font-medium text-muted-foreground">
                #
              </div>
              <div className="w-10 shrink-0" />
              <div className="flex-1 min-w-0 text-xs font-medium text-muted-foreground">
                Item
              </div>
              <div className="hidden sm:block text-xs font-medium text-muted-foreground w-24 text-right shrink-0">
                Last Played
              </div>
            </div>
            <VirtualizedList
              items={entries}
              totalCount={totalCount}
              hasNextPage={query.hasNextPage}
              isFetchingNextPage={query.isFetchingNextPage}
              fetchNextPage={() => {
                void query.fetchNextPage();
              }}
              renderItem={(entry, index) => (
                <ContinueListeningRow
                  entry={entry}
                  index={index}
                  onPlayAlbum={handlePlayAlbum}
                  onPlayPlaylist={handlePlayPlaylist}
                  onPlaySource={handlePlaySource}
                  forgottenFavoritesHref={forgottenFavoritesHref}
                />
              )}
              renderSkeleton={() => (
                <MediaRowSkeleton showIndex showRightContent />
              )}
              getItemKey={getEntryKey}
              estimateItemHeight={56}
            />
          </>
        ) : section.kind === "song" && hasItems && songQueueSource ? (
          <>
            <SongListHeader
              columnVisibility={songColumnVisibility}
              showCover
              stickyTop="72px"
              sortConfig={sortConfig}
              onSortChange={setSortConfig}
            />
            <VirtualizedList
              items={songs}
              totalCount={totalCount}
              hasNextPage={query.hasNextPage}
              isFetchingNextPage={query.isFetchingNextPage}
              fetchNextPage={() => {
                void query.fetchNextPage();
              }}
              renderItem={(song, index) => (
                <SongRow
                  song={song}
                  index={songColumnVisibility.trackNumber ? index : undefined}
                  songIndex={index}
                  showCover
                  inlineImagesRequested
                  showArtist={songColumnVisibility.artist}
                  showAlbum={songColumnVisibility.album}
                  showDuration={songColumnVisibility.duration}
                  showPlayCount={songColumnVisibility.playCount}
                  showPlayStarts={songColumnVisibility.playStarts}
                  showListeningTime={songColumnVisibility.listeningTime}
                  showLikes={songColumnVisibility.likes}
                  showYear={songColumnVisibility.year}
                  showDateAdded={songColumnVisibility.dateAdded}
                  showLastPlayed={songColumnVisibility.lastPlayed}
                  showStarred={songColumnVisibility.starred}
                  showGenre={songColumnVisibility.genre}
                  showBitRate={songColumnVisibility.bitRate}
                  showFormat={songColumnVisibility.format}
                  showRating={songColumnVisibility.rating}
                  queueSource={songQueueSource}
                />
              )}
              renderSkeleton={() => (
                <SongRowSkeleton
                  showCover
                  showIndex={songColumnVisibility.trackNumber}
                />
              )}
              getItemKey={(song) => song.id}
              estimateItemHeight={56}
            />
          </>
        ) : section.kind === "album" && hasItems ? (
          <>
            <AlbumListHeader
              columnVisibility={albumColumnVisibility}
              showIndex={albumColumnVisibility.showIndex}
              stickyTop="72px"
            />
            <VirtualizedList
              items={albums}
              totalCount={totalCount}
              hasNextPage={query.hasNextPage}
              isFetchingNextPage={query.isFetchingNextPage}
              fetchNextPage={() => {
                void query.fetchNextPage();
              }}
              renderItem={(album, index) => (
                <AlbumCardCompact
                  album={album}
                  index={albumColumnVisibility.showIndex ? index : undefined}
                  onPlay={handlePlayAlbumById}
                  showArtist={albumColumnVisibility.artist}
                  showYear={albumColumnVisibility.year}
                  showSongCount={albumColumnVisibility.songCount}
                  showDuration={albumColumnVisibility.duration}
                  showGenre={albumColumnVisibility.genre}
                  showStarred={albumColumnVisibility.starred}
                  showRating={albumColumnVisibility.rating}
                  showDateAdded={albumColumnVisibility.dateAdded}
                />
              )}
              renderSkeleton={() => (
                <MediaRowSkeleton
                  showIndex={albumColumnVisibility.showIndex}
                  showRightContent
                />
              )}
              getItemKey={(album) => album.id}
              estimateItemHeight={56}
            />
          </>
        ) : hasFilter ? (
          <EmptyFilterState message="No items match your filter" />
        ) : (
          <EmptyState icon={section.icon} title={section.emptyTitle} />
        )}
      </div>

      <div className="h-24" />
    </div>
  );
}
