import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { useState, useEffect, Suspense } from "react";
import { useAtom, useAtomValue, useSetAtom } from "jotai";
import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { MoreHorizontal } from "lucide-react";
import { useAuth } from "@/lib/hooks/use-auth";
import { useIsMounted } from "@/lib/hooks/use-is-mounted";
import { useDebounce } from "@/lib/hooks/use-debounce";
import { useTrackSelection } from "@/lib/hooks/use-track-selection";
import { startQueueAtom, type QueueSourceType } from "@/lib/store/server-queue";
import {
  applySearchTermsToQueueAtom,
  albumDetailViewModeAtom,
  albumDetailSortAtom,
  albumDetailColumnVisibilityAtom,
} from "@/lib/store/ui";
import { getClient } from "@/lib/api/client";
import { queueTextFilter } from "@/lib/queue/source-filters";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import {
  SongRow,
  SongRowSkeleton,
  SongCard,
  SongCardSkeleton,
} from "@/components/browse/song-row";
import { AlbumDropdownMenu } from "@/components/browse/album-context-menu";
import { BulkActionsBar } from "@/components/shared/bulk-actions-bar";
import { DetailHeader } from "@/components/shared/detail-header";
import { ActionBar } from "@/components/shared/action-bar";
import {
  SongListToolbar,
  MobileFilterInput,
  AlbumDetailDrawerMenuItems,
} from "@/components/shared/song-list-toolbar";
import { SongListHeader } from "@/components/shared/song-list-header";
import {
  VirtualizedGrid,
  VirtualizedList,
} from "@/components/shared/virtualized-grid";
import { EmptyState, EmptyFilterState } from "@/components/shared/empty-state";
import { formatTotalDuration, formatCount } from "@/lib/utils/format";
import { cn } from "@/lib/utils";

function AlbumDetailContent() {
  const pageSize = 100;
  const [searchParams] = useSearchParams();
  const id = searchParams.get("id");
  const songId = searchParams.get("songId");
  const navigate = useNavigate();
  const { isReady, isLoading: authLoading } = useAuth({
    redirectToLogin: true,
  });
  const isMounted = useIsMounted();
  const startQueue = useSetAtom(startQueueAtom);

  // Filter state
  const [filter, setFilter] = useState("");
  const debouncedFilter = useDebounce(filter, 300);
  const applySearchTermsToQueue = useAtomValue(applySearchTermsToQueueAtom);

  // View settings
  const [viewMode, setViewMode] = useAtom(albumDetailViewModeAtom);
  const [sortConfig, setSortConfig] = useAtom(albumDetailSortAtom);
  const [columnVisibility, setColumnVisibility] = useAtom(
    albumDetailColumnVisibilityAtom,
  );

  // Redirect to library if no ID
  useEffect(() => {
    if (!id && isMounted && !authLoading) {
      navigate("/library", { replace: true });
    }
  }, [id, isMounted, authLoading, navigate]);

  const { data: albumData, isLoading: isAlbumLoading } = useQuery({
    queryKey: ["album", id],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      const response = await client.getAlbum(id!);
      return response.album;
    },
    enabled: isReady && !!id,
  });

  const songsQuery = useInfiniteQuery({
    queryKey: [
      "album-songs",
      id,
      sortConfig.field,
      sortConfig.direction,
      debouncedFilter,
    ],
    initialPageParam: 0,
    queryFn: async ({ pageParam }) => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.getAlbumSongs(id!, {
        offset: pageParam,
        count: pageSize,
        sort: sortConfig.field === "custom" ? "trackNumber" : sortConfig.field,
        sortDir: sortConfig.direction,
        filter: debouncedFilter.trim() || null,
      });
    },
    getNextPageParam: (lastPage) => {
      const nextOffset = lastPage.offset + lastPage.songs.length;
      return nextOffset < lastPage.total ? nextOffset : undefined;
    },
    enabled: isReady && !!id,
  });

  const displaySongs =
    songsQuery.data?.pages.flatMap((page) => page.songs) ?? [];
  const totalSongs =
    songsQuery.data?.pages[0]?.total ?? albumData?.songCount ?? 0;

  // Detect multi-disc albums for disc header display
  const isMultiDisc = displaySongs.some(
    (s) =>
      s.discNumber !== undefined && s.discNumber !== null && s.discNumber > 1,
  );

  // Find highlighted song index from songId query param
  const highlightedSongIndex = songId
    ? displaySongs.findIndex((s) => s.id === songId)
    : -1;

  // Multi-selection support
  const selection = useTrackSelection(displaySongs);

  // Queue source for album songs - server materializes with same sort/filter
  const queueFilter = queueTextFilter(debouncedFilter, applySearchTermsToQueue);
  const albumQueueSource = {
    type: "album" as QueueSourceType,
    id: id,
    name: albumData?.name ?? "Album",
    filters: queueFilter,
    sort:
      sortConfig.field !== "custom"
        ? {
            field: sortConfig.field,
            direction: sortConfig.direction,
          }
        : undefined,
  };

  const coverArtUrl = albumData?.coverArt
    ? getClient()?.getCoverArtUrl(albumData.coverArt, 400)
    : undefined;

  const fullSizeCoverUrl = albumData?.coverArt
    ? getClient()?.getCoverArtUrl(albumData.coverArt, "large")
    : undefined;

  const totalDuration = albumData?.duration ?? 0;

  const handlePlayAll = () => {
    if (id && displaySongs.length > 0) {
      startQueue({
        sourceType: "album",
        sourceId: id,
        sourceName: albumData?.name,
        startIndex: 0,
        shuffle: false,
        filters: queueFilter,
        sort:
          sortConfig.field !== "custom"
            ? {
                field: sortConfig.field,
                direction: sortConfig.direction,
              }
            : undefined,
      });
    }
  };

  const handleShuffle = () => {
    if (id && displaySongs.length > 0) {
      startQueue({
        sourceType: "album",
        sourceId: id,
        sourceName: albumData?.name,
        startIndex: 0,
        shuffle: true,
        filters: queueFilter,
        sort:
          sortConfig.field !== "custom"
            ? {
                field: sortConfig.field,
                direction: sortConfig.direction,
              }
            : undefined,
      });
    }
  };

  const handlePlaySelected = () => {
    const selectedSongs = selection.getSelectedSongs();
    if (selectedSongs.length > 0) {
      startQueue({
        sourceType: "other",
        sourceName: `${albumData?.name} (selection)`,
        songIds: selectedSongs.map((s) => s.id),
        shuffle: false,
      });
      selection.clearSelection();
    }
  };

  const handleShuffleSelected = () => {
    const selectedSongs = selection.getSelectedSongs();
    if (selectedSongs.length > 0) {
      startQueue({
        sourceType: "other",
        sourceName: `${albumData?.name} (selection)`,
        songIds: selectedSongs.map((s) => s.id),
        shuffle: true,
      });
      selection.clearSelection();
    }
  };

  // Always render the same loading state on server and during hydration
  // This prevents hydration mismatches
  if (!isMounted || authLoading) {
    return (
      <div className="flex items-center justify-center min-h-dvh">
        <Skeleton className="w-32 h-8" />
      </div>
    );
  }

  if (!id) {
    return null;
  }

  return (
    <div className="min-h-dvh">
      {/* Header with blurred background */}
      <DetailHeader
        showBackButton
        coverUrl={coverArtUrl}
        fullSizeCoverUrl={fullSizeCoverUrl}
        coverAlt={albumData?.name || "Album"}
        colorSeed={albumData?.name}
        coverType="album"
        coverSize="md"
        useBlurredBackground
        label="Album"
        title={albumData?.name || "Album"}
        isLoading={isAlbumLoading}
        subtitle={
          albumData && (
            <>
              <Link
                to={`/library/artists/details?id=${albumData.artistId}`}
                className="font-semibold text-foreground hover:underline"
              >
                {albumData.artist}
              </Link>
              {albumData.year && (
                <>
                  <span>•</span>
                  <span>{albumData.year}</span>
                </>
              )}
              {albumData.genre && (
                <>
                  <span>•</span>
                  <span>{albumData.genre}</span>
                </>
              )}
              <span>•</span>
              <span>{formatCount(albumData.songCount ?? 0, "song")}</span>
              <span>•</span>
              <span>{formatTotalDuration(totalDuration)}</span>
            </>
          )
        }
      />

      {/* Action bar with toolbar */}
      <ActionBar
        onPlayAll={handlePlayAll}
        onShuffle={handleShuffle}
        disablePlay={songsQuery.isLoading || totalSongs === 0}
        showShuffleOnMobile
        toolbar={
          <SongListToolbar
            filter={filter}
            onFilterChange={setFilter}
            filterPlaceholder="Filter songs..."
            sortConfig={sortConfig}
            onSortChange={setSortConfig}
            columnVisibility={columnVisibility}
            onColumnVisibilityChange={setColumnVisibility}
            viewMode={viewMode}
            onViewModeChange={setViewMode}
            showTrackNumber
          />
        }
        mobileFilter={
          <MobileFilterInput
            filter={filter}
            onFilterChange={setFilter}
            placeholder="Filter songs..."
          />
        }
        compactMobile
        alwaysVisibleChildren={
          albumData && (
            <AlbumDropdownMenu
              album={albumData}
              onPlay={handlePlayAll}
              drawerExtraContent={
                <AlbumDetailDrawerMenuItems
                  sortConfig={sortConfig}
                  onSortChange={setSortConfig}
                  viewMode={viewMode}
                  onViewModeChange={setViewMode}
                  columnVisibility={columnVisibility}
                  onColumnVisibilityChange={setColumnVisibility}
                  showTrackNumber
                />
              }
              trigger={
                <Button
                  aria-label="More options"
                  variant="ghost"
                  size="icon"
                  className="h-10 w-10"
                >
                  <MoreHorizontal className="w-5 h-5" />
                </Button>
              }
            />
          )
        }
      />

      {/* Song list */}
      <div
        className={cn(
          "px-4 lg:px-6 py-4",
          selection.hasSelection && "select-none",
        )}
      >
        {songsQuery.isLoading ? (
          viewMode === "grid" ? (
            <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 gap-4">
              {Array.from({ length: 12 }).map((_, i) => (
                <SongCardSkeleton key={i} />
              ))}
            </div>
          ) : (
            <div className="space-y-1">
              {Array.from({ length: 10 }).map((_, i) => (
                <SongRowSkeleton
                  key={i}
                  showCover
                  showIndex={columnVisibility.trackNumber}
                />
              ))}
            </div>
          )
        ) : displaySongs.length > 0 ? (
          viewMode === "grid" ? (
            <VirtualizedGrid
              items={displaySongs}
              renderItem={(song, index) => (
                <SongCard
                  song={song}
                  index={index}
                  queueSource={albumQueueSource}
                  isSelected={selection.isSelected(song.id)}
                  isSelectionMode={selection.hasSelection}
                  onSelect={selection.handleSelect}
                />
              )}
              renderSkeleton={() => <SongCardSkeleton />}
              getItemKey={(song) => song.id}
              totalCount={totalSongs}
              hasNextPage={songsQuery.hasNextPage}
              isFetchingNextPage={songsQuery.isFetchingNextPage}
              fetchNextPage={() => {
                void songsQuery.fetchNextPage();
              }}
            />
          ) : (
            <>
              <SongListHeader
                columnVisibility={columnVisibility}
                showCover
                sortConfig={sortConfig}
                onSortChange={setSortConfig}
              />
              <VirtualizedList
                items={displaySongs}
                renderItem={(song, index) => (
                  <SongRow
                    song={song}
                    index={columnVisibility.trackNumber ? index : undefined}
                    trackNumber={song.track}
                    discHeader={
                      isMultiDisc &&
                      song.discNumber != null &&
                      (index === 0 ||
                        displaySongs[index - 1]?.discNumber !== song.discNumber)
                        ? song.discNumber
                        : undefined
                    }
                    showCover
                    showArtist={columnVisibility.artist}
                    showAlbum={columnVisibility.album}
                    showDuration={columnVisibility.duration}
                    showPlayCount={columnVisibility.playCount}
                    showPlayStarts={columnVisibility.playStarts}
                    showListeningTime={columnVisibility.listeningTime}
                    showLikes={columnVisibility.likes}
                    showYear={columnVisibility.year}
                    showDateAdded={columnVisibility.dateAdded}
                    showLastPlayed={columnVisibility.lastPlayed}
                    showStarred={columnVisibility.starred}
                    showGenre={columnVisibility.genre}
                    showBitRate={columnVisibility.bitRate}
                    showFormat={columnVisibility.format}
                    showRating={columnVisibility.rating}
                    queueSource={albumQueueSource}
                    isSelected={selection.isSelected(song.id)}
                    isSelectionMode={selection.hasSelection}
                    onSelect={selection.handleSelect}
                    isHighlighted={!!songId && song.id === songId}
                  />
                )}
                renderSkeleton={() => (
                  <SongRowSkeleton
                    showCover
                    showIndex={columnVisibility.trackNumber}
                  />
                )}
                getItemKey={(song) => song.id}
                estimateItemHeight={56}
                totalCount={totalSongs}
                hasNextPage={songsQuery.hasNextPage}
                isFetchingNextPage={songsQuery.isFetchingNextPage}
                fetchNextPage={() => {
                  void songsQuery.fetchNextPage();
                }}
                scrollToIndex={
                  highlightedSongIndex >= 0 ? highlightedSongIndex : undefined
                }
                autoScrollMargin
              />
            </>
          )
        ) : debouncedFilter.trim() ? (
          <EmptyFilterState message="No songs match your filter" />
        ) : (
          <EmptyState
            title="No songs in this album"
            description="This album appears to be empty."
          />
        )}
      </div>

      {/* Bulk actions bar */}
      <BulkActionsBar
        selectedCount={selection.selectedCount}
        onClear={selection.clearSelection}
        onPlayNow={handlePlaySelected}
        onShuffle={handleShuffleSelected}
        onPlayNext={() => selection.addSelectedToQueue("next")}
        onAddToQueue={() => selection.addSelectedToQueue("end")}
        onStar={() => selection.starSelected(true)}
        onUnstar={() => selection.starSelected(false)}
        onSelectAll={selection.selectAll}
        getSelectedSongs={selection.getSelectedSongs}
      />

      {/* Spacer for player bar */}
      <div className="h-24" />
    </div>
  );
}

export default function AlbumDetailPage() {
  return (
    <Suspense
      fallback={
        <div className="flex items-center justify-center min-h-dvh">
          <Skeleton className="w-32 h-8" />
        </div>
      }
    >
      <AlbumDetailContent />
    </Suspense>
  );
}
