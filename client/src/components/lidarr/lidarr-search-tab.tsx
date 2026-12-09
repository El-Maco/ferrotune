import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Check,
  Disc3,
  Loader2,
  Plus,
  Radio,
  RefreshCw,
  Search,
} from "lucide-react";
import { toast } from "sonner";
import { getClient } from "@/lib/api/client";
import type { LidarrAlbumResult } from "@/lib/api/generated/LidarrAlbumResult";
import type { LidarrArtistResult } from "@/lib/api/generated/LidarrArtistResult";
import type { LidarrMonitorMode } from "@/lib/api/generated/LidarrMonitorMode";
import { CoverImage } from "@/components/shared/cover-image";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Skeleton } from "@/components/ui/skeleton";
import { lidarrTrackProgress, useLidarrStatus } from "@/lib/hooks/use-lidarr";
import { cn } from "@/lib/utils";

const MONITOR_OPTIONS: {
  value: LidarrMonitorMode;
  label: string;
  description: string;
}[] = [
  {
    value: "none",
    label: "Add unmonitored",
    description: "Add the artist without downloading anything.",
  },
  {
    value: "missing",
    label: "Missing albums",
    description: "Monitor albums Lidarr does not have yet.",
  },
  {
    value: "all",
    label: "Everything",
    description: "Monitor every album Lidarr knows about.",
  },
  {
    value: "future",
    label: "Future releases",
    description: "Only monitor releases that come out later.",
  },
  {
    value: "latest",
    label: "Latest release",
    description: "Monitor only the newest release.",
  },
  {
    value: "first",
    label: "First release",
    description: "Monitor only the earliest release.",
  },
];

function albumTypeLabel(album: LidarrAlbumResult): string {
  const types = [album.albumType, ...album.secondaryTypes].filter(Boolean);
  if (types.length === 0) return "Release";
  return types.join(" · ");
}

function statusBadges(album: LidarrAlbumResult) {
  return (
    <div className="flex flex-wrap items-center gap-1.5">
      {album.inLibrary && (
        <Badge
          variant="outline"
          className="border-green-600/40 text-green-700 dark:text-green-400"
        >
          In your library
        </Badge>
      )}
      {album.inLidarr ? (
        <Badge variant={album.monitored ? "default" : "secondary"}>
          {album.monitored ? "Monitored" : "In Lidarr"}
        </Badge>
      ) : (
        <Badge variant="outline">Not in Lidarr</Badge>
      )}
      {album.inLidarr && (
        <span className="text-xs text-muted-foreground">
          {album.trackFileCount}/{album.trackCount} tracks
        </span>
      )}
    </div>
  );
}

export function LidarrSearchTab({ query }: { query: string }) {
  const { available } = useLidarrStatus();
  const queryClient = useQueryClient();
  const [artistId, setArtistId] = useState<string | null>(null);
  const trimmed = query.trim();
  const enabled = available && trimmed.length >= 2;

  const searchQuery = useQuery({
    queryKey: ["lidarrSearch", trimmed],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.searchLidarr({ query: trimmed, kind: "all" });
    },
    enabled,
    staleTime: 60_000,
    retry: false,
  });

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ["lidarrSearch"] });
    queryClient.invalidateQueries({ queryKey: ["lidarrMatch"] });
    queryClient.invalidateQueries({ queryKey: ["lidarrArtist"] });
  };

  const addRelease = useMutation({
    mutationFn: async (album: LidarrAlbumResult) => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.addLidarrArtist({
        foreignArtistId: album.foreignArtistId,
        artistName: album.artistName,
        monitor: "none",
        albumsToMonitor: [album.foreignAlbumId],
        searchForMissingAlbums: true,
      });
    },
    onSuccess: (result) => {
      toast.success(
        result.added
          ? "Artist added and release queued in Lidarr"
          : "Release monitoring enabled in Lidarr",
      );
      invalidate();
    },
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    },
  });

  const toggleAlbum = useMutation({
    mutationFn: async (album: LidarrAlbumResult) => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.setLidarrAlbumsMonitored({
        albumIds: [album.lidarrId],
        monitored: !album.monitored,
      });
    },
    onSuccess: (_result, album) => {
      toast.success(
        album.monitored ? "Unmonitored in Lidarr" : "Monitoring in Lidarr",
      );
      invalidate();
    },
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    },
  });

  const searchAlbum = useMutation({
    mutationFn: async (album: LidarrAlbumResult) => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.lidarrCommand({
        kind: "albumSearch",
        artistId: null,
        albumIds: [album.lidarrId],
      });
    },
    onSuccess: () => toast.success("Search started in Lidarr"),
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    },
  });

  if (!available) return null;

  if (trimmed.length < 2) {
    return (
      <div className="py-16 text-center text-muted-foreground">
        Type at least 2 characters to search Lidarr.
      </div>
    );
  }

  if (searchQuery.isLoading) {
    return (
      <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
        {Array.from({ length: 10 }).map((_, index) => (
          <div key={index}>
            <Skeleton className="aspect-square rounded-md" />
            <Skeleton className="mt-3 h-4 w-3/4" />
            <Skeleton className="mt-2 h-3 w-1/2" />
          </div>
        ))}
      </div>
    );
  }

  if (searchQuery.isError) {
    return (
      <div className="py-16 text-center">
        <Radio className="mx-auto mb-4 h-10 w-10 text-muted-foreground" />
        <h2 className="text-lg font-semibold">Could not search Lidarr</h2>
        <p className="mb-4 text-sm text-muted-foreground">
          {searchQuery.error instanceof Error
            ? searchQuery.error.message
            : "Lidarr did not answer."}
        </p>
        <Button
          variant="outline"
          size="sm"
          onClick={() => searchQuery.refetch()}
        >
          <RefreshCw className="mr-1.5 h-4 w-4" />
          Retry
        </Button>
      </div>
    );
  }

  const artists = searchQuery.data?.artists ?? [];
  const albums = searchQuery.data?.albums ?? [];
  if (artists.length === 0 && albums.length === 0) {
    return (
      <div className="py-16 text-center">
        <Search className="mx-auto mb-4 h-10 w-10 text-muted-foreground" />
        <h2 className="text-lg font-semibold">No Lidarr results</h2>
        <p className="text-sm text-muted-foreground">
          Nothing matched &quot;{trimmed}&quot; in Lidarr&apos;s MusicBrainz
          catalog.
        </p>
      </div>
    );
  }

  return (
    <div className="space-y-8">
      <div className="flex items-center gap-2 text-sm text-muted-foreground">
        <Radio className="h-4 w-4" />
        <span>
          Results from Lidarr&apos;s MusicBrainz catalog. Items you already own
          are labeled.
        </span>
        {searchQuery.isFetching && (
          <Loader2 className="h-3.5 w-3.5 animate-spin" />
        )}
      </div>

      {artists.length > 0 && (
        <section>
          <h2 className="mb-4 text-xl font-bold">Artists</h2>
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
            {artists.map((artist) => (
              <LidarrArtistCard
                key={artist.foreignArtistId}
                artist={artist}
                onOpen={() => setArtistId(artist.foreignArtistId)}
              />
            ))}
          </div>
        </section>
      )}

      {albums.length > 0 && (
        <section>
          <h2 className="mb-4 text-xl font-bold">Releases</h2>
          <div className="space-y-1">
            {albums.map((album) => (
              <div
                key={album.foreignAlbumId}
                className="flex items-center gap-3 rounded-lg px-2 py-2 transition-colors hover:bg-muted/40"
              >
                <CoverImage
                  src={album.imageUrl}
                  alt={album.title}
                  colorSeed={`${album.artistName} ${album.title}`}
                  type="album"
                  size="sm"
                  className="shrink-0 rounded"
                />
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <p className="truncate font-medium">{album.title}</p>
                    {album.year && (
                      <span className="shrink-0 text-xs text-muted-foreground">
                        {album.year}
                      </span>
                    )}
                  </div>
                  <p className="truncate text-sm text-muted-foreground">
                    {album.artistName} · {albumTypeLabel(album)}
                  </p>
                  <div className="mt-1">{statusBadges(album)}</div>
                </div>
                <LidarrAlbumActions
                  album={album}
                  adding={addRelease.isPending}
                  toggling={toggleAlbum.isPending}
                  searching={searchAlbum.isPending}
                  onAdd={() => addRelease.mutate(album)}
                  onToggle={() => toggleAlbum.mutate(album)}
                  onSearch={() => searchAlbum.mutate(album)}
                />
              </div>
            ))}
          </div>
        </section>
      )}

      <LidarrArtistDialog
        foreignArtistId={artistId}
        onOpenChange={(open) => {
          if (!open) setArtistId(null);
        }}
        onChanged={invalidate}
      />
    </div>
  );
}

function LidarrArtistCard({
  artist,
  onOpen,
}: {
  artist: LidarrArtistResult;
  onOpen: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onOpen}
      className="group block overflow-hidden rounded-lg bg-card text-left transition-colors hover:bg-accent/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
      <CoverImage
        src={artist.imageUrl}
        alt={artist.artistName}
        colorSeed={artist.artistName}
        type="artist"
        className="rounded-t-lg"
      />
      <div className="space-y-1.5 p-3">
        <p className="truncate font-semibold">{artist.artistName}</p>
        {artist.disambiguation && (
          <p className="truncate text-xs text-muted-foreground">
            {artist.disambiguation}
          </p>
        )}
        <div className="flex flex-wrap gap-1">
          {artist.inLibrary && (
            <Badge
              variant="outline"
              className="border-green-600/40 text-green-700 dark:text-green-400"
            >
              In library
            </Badge>
          )}
          {artist.inLidarr ? (
            <Badge variant={artist.monitored ? "default" : "secondary"}>
              {artist.monitored ? "Monitored" : "In Lidarr"}
            </Badge>
          ) : (
            <Badge variant="outline">Not in Lidarr</Badge>
          )}
        </div>
        <p className="text-xs text-muted-foreground">
          {artist.albumCount} album{artist.albumCount === 1 ? "" : "s"}
          {artist.trackCount > 0
            ? ` · ${artist.trackFileCount}/${artist.trackCount} tracks`
            : ""}
        </p>
      </div>
    </button>
  );
}

function LidarrAlbumActions({
  album,
  adding,
  toggling,
  searching,
  onAdd,
  onToggle,
  onSearch,
}: {
  album: LidarrAlbumResult;
  adding: boolean;
  toggling: boolean;
  searching: boolean;
  onAdd: () => void;
  onToggle: () => void;
  onSearch: () => void;
}) {
  if (!album.inLidarr) {
    return (
      <Button
        size="sm"
        variant="outline"
        className="shrink-0 gap-1.5"
        onClick={onAdd}
        disabled={adding}
      >
        {adding ? (
          <Loader2 className="h-3.5 w-3.5 animate-spin" />
        ) : (
          <Plus className="h-3.5 w-3.5" />
        )}
        Add release
      </Button>
    );
  }

  return (
    <div className="flex shrink-0 items-center gap-1">
      <Button
        size="sm"
        variant={album.monitored ? "secondary" : "outline"}
        onClick={onToggle}
        disabled={toggling}
      >
        {album.monitored ? "Unmonitor" : "Monitor"}
      </Button>
      <Button
        size="icon"
        variant="ghost"
        className="h-8 w-8"
        onClick={onSearch}
        disabled={searching}
        aria-label="Search this release in Lidarr"
      >
        {searching ? (
          <Loader2 className="h-4 w-4 animate-spin" />
        ) : (
          <Search className="h-4 w-4" />
        )}
      </Button>
    </div>
  );
}

function LidarrArtistDialog({
  foreignArtistId,
  onOpenChange,
  onChanged,
}: {
  foreignArtistId: string | null;
  onOpenChange: (open: boolean) => void;
  onChanged: () => void;
}) {
  const queryClient = useQueryClient();
  const [mode, setMode] = useState<LidarrMonitorMode>("none");
  const [selectedAlbums, setSelectedAlbums] = useState<string[]>([]);

  const detailQuery = useQuery({
    queryKey: ["lidarrArtist", foreignArtistId],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.getLidarrArtist(foreignArtistId!);
    },
    enabled: Boolean(foreignArtistId),
    staleTime: 30_000,
    retry: false,
  });

  const artist = detailQuery.data?.artist;
  const albums = detailQuery.data?.albums ?? [];

  const addArtist = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client || !artist) throw new Error("Not connected");
      return client.addLidarrArtist({
        foreignArtistId: artist.foreignArtistId,
        artistName: artist.artistName,
        monitor: selectedAlbums.length > 0 ? "none" : mode,
        albumsToMonitor: selectedAlbums,
        searchForMissingAlbums: true,
      });
    },
    onSuccess: (result) => {
      toast.success(
        result.added
          ? `${artist?.artistName} added to Lidarr`
          : "Lidarr updated",
      );
      setMode("none");
      setSelectedAlbums([]);
      queryClient.invalidateQueries({ queryKey: ["lidarrArtist"] });
      queryClient.invalidateQueries({ queryKey: ["lidarrSearch"] });
      queryClient.invalidateQueries({ queryKey: ["lidarrMatch"] });
      onChanged();
    },
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Failed to add artist",
      );
    },
  });

  const toggleArtist = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client || !artist) throw new Error("Not connected");
      return client.setLidarrArtistsMonitored({
        artistIds: [artist.lidarrId],
        monitored: !artist.monitored,
      });
    },
    onSuccess: () => {
      toast.success("Lidarr artist updated");
      queryClient.invalidateQueries({ queryKey: ["lidarrArtist"] });
      queryClient.invalidateQueries({ queryKey: ["lidarrSearch"] });
      queryClient.invalidateQueries({ queryKey: ["lidarrMatch"] });
      onChanged();
    },
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    },
  });

  const toggleAlbum = useMutation({
    mutationFn: async (album: LidarrAlbumResult) => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.setLidarrAlbumsMonitored({
        albumIds: [album.lidarrId],
        monitored: !album.monitored,
      });
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["lidarrArtist"] });
      queryClient.invalidateQueries({ queryKey: ["lidarrSearch"] });
      queryClient.invalidateQueries({ queryKey: ["lidarrMatch"] });
    },
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    },
  });

  const searchMissing = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client || !artist) throw new Error("Not connected");
      return client.lidarrCommand({
        kind: "missingAlbumSearch",
        artistId: artist.lidarrId,
        albumIds: [],
      });
    },
    onSuccess: () => toast.success("Lidarr is searching for missing albums"),
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    },
  });

  const open = Boolean(foreignArtistId);
  const chooseReleases = selectedAlbums.length > 0;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
        {detailQuery.isLoading ? (
          <div className="flex items-center justify-center py-12">
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
          </div>
        ) : detailQuery.isError || !artist ? (
          <div className="py-8 text-center text-sm text-muted-foreground">
            Could not load this artist from Lidarr.
          </div>
        ) : (
          <>
            <DialogHeader>
              <div className="flex items-start gap-3">
                <CoverImage
                  src={artist.imageUrl}
                  alt={artist.artistName}
                  colorSeed={artist.artistName}
                  type="artist"
                  size="lg"
                  className="shrink-0 rounded"
                />
                <div className="min-w-0">
                  <DialogTitle className="truncate">
                    {artist.artistName}
                  </DialogTitle>
                  <DialogDescription>
                    {artist.inLidarr
                      ? `${artist.trackFileCount}/${artist.trackCount} tracks in Lidarr`
                      : "Not in Lidarr yet"}
                    {artist.disambiguation ? ` · ${artist.disambiguation}` : ""}
                  </DialogDescription>
                  <div className="mt-2 flex flex-wrap gap-1.5">
                    {artist.inLibrary && (
                      <Badge
                        variant="outline"
                        className="border-green-600/40 text-green-700 dark:text-green-400"
                      >
                        In your library
                      </Badge>
                    )}
                    {artist.inLidarr && (
                      <Badge
                        variant={artist.monitored ? "default" : "secondary"}
                      >
                        {artist.monitored ? "Monitored" : "Unmonitored"}
                      </Badge>
                    )}
                  </div>
                </div>
              </div>
            </DialogHeader>

            {artist.overview && (
              <p className="text-sm text-muted-foreground">{artist.overview}</p>
            )}

            {artist.inLidarr && (
              <div className="flex flex-wrap gap-2">
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => toggleArtist.mutate()}
                  disabled={toggleArtist.isPending}
                >
                  {artist.monitored ? "Unmonitor artist" : "Monitor artist"}
                </Button>
                <Button
                  size="sm"
                  variant="outline"
                  onClick={() => searchMissing.mutate()}
                  disabled={searchMissing.isPending}
                >
                  {searchMissing.isPending ? (
                    <Loader2 className="mr-1.5 h-4 w-4 animate-spin" />
                  ) : (
                    <Search className="mr-1.5 h-4 w-4" />
                  )}
                  Search missing
                </Button>
              </div>
            )}

            {!artist.inLidarr && (
              <div className="space-y-3">
                <h3 className="text-sm font-medium">
                  What should Lidarr monitor?
                </h3>
                <div className="grid gap-2 sm:grid-cols-2">
                  {MONITOR_OPTIONS.map((option) => (
                    <button
                      key={option.value}
                      type="button"
                      onClick={() => {
                        setMode(option.value);
                        setSelectedAlbums([]);
                      }}
                      className={cn(
                        "rounded-lg border p-3 text-left transition-colors",
                        !chooseReleases && mode === option.value
                          ? "border-primary bg-primary/5"
                          : "border-border hover:bg-muted/40",
                      )}
                    >
                      <span className="flex items-center gap-2 text-sm font-medium">
                        {!chooseReleases && mode === option.value && (
                          <Check className="h-3.5 w-3.5 text-primary" />
                        )}
                        {option.label}
                      </span>
                      <span className="mt-0.5 block text-xs text-muted-foreground">
                        {option.description}
                      </span>
                    </button>
                  ))}
                </div>
                <p className="text-xs text-muted-foreground">
                  Selecting specific releases below overrides the monitor
                  choice.
                </p>
              </div>
            )}

            <div className="space-y-2">
              <h3 className="text-sm font-medium">
                {artist.inLidarr ? "Releases" : "Choose releases (optional)"}
              </h3>
              {albums.length === 0 ? (
                <p className="text-sm text-muted-foreground">
                  No releases returned by Lidarr.
                </p>
              ) : (
                <div className="space-y-1">
                  {albums.map((album) => {
                    const isSelected = selectedAlbums.includes(
                      album.foreignAlbumId,
                    );
                    return (
                      <div
                        key={album.foreignAlbumId}
                        className="flex items-center gap-3 rounded-md px-2 py-1.5 hover:bg-muted/40"
                      >
                        {artist.inLidarr ? (
                          <Disc3 className="h-4 w-4 shrink-0 text-muted-foreground" />
                        ) : (
                          <button
                            type="button"
                            aria-label={`Monitor ${album.title}`}
                            onClick={() =>
                              setSelectedAlbums((current) =>
                                isSelected
                                  ? current.filter(
                                      (id) => id !== album.foreignAlbumId,
                                    )
                                  : [...current, album.foreignAlbumId],
                              )
                            }
                            className={cn(
                              "flex h-4 w-4 shrink-0 items-center justify-center rounded border",
                              isSelected
                                ? "border-primary bg-primary text-primary-foreground"
                                : "border-muted-foreground/40",
                            )}
                          >
                            {isSelected && <Check className="h-3 w-3" />}
                          </button>
                        )}
                        <div className="min-w-0 flex-1">
                          <p className="truncate text-sm font-medium">
                            {album.title}
                          </p>
                          <p className="truncate text-xs text-muted-foreground">
                            {albumTypeLabel(album)}
                            {album.year ? ` · ${album.year}` : ""}
                            {album.inLibrary ? " · In your library" : ""}
                          </p>
                        </div>
                        {artist.inLidarr && (
                          <Button
                            size="sm"
                            variant={album.monitored ? "secondary" : "outline"}
                            onClick={() => toggleAlbum.mutate(album)}
                            disabled={toggleAlbum.isPending}
                          >
                            {album.monitored ? "Unmonitor" : "Monitor"}
                          </Button>
                        )}
                        <span className="text-xs text-muted-foreground">
                          {lidarrTrackProgress(
                            album.trackFileCount,
                            album.trackCount,
                          )}
                        </span>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>

            {!artist.inLidarr && (
              <div className="flex items-center justify-between gap-3">
                <p className="text-xs text-muted-foreground">
                  {chooseReleases
                    ? `${selectedAlbums.length} selected release${
                        selectedAlbums.length === 1 ? "" : "s"
                      } will be monitored and searched.`
                    : "Uses Lidarr's default profiles and root folder."}
                </p>
                <Button
                  onClick={() => addArtist.mutate()}
                  disabled={addArtist.isPending}
                >
                  {addArtist.isPending ? (
                    <Loader2 className="mr-1.5 h-4 w-4 animate-spin" />
                  ) : (
                    <Plus className="mr-1.5 h-4 w-4" />
                  )}
                  Add to Lidarr
                </Button>
              </div>
            )}
          </>
        )}
      </DialogContent>
    </Dialog>
  );
}
