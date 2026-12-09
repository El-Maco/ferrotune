import { ExternalLink, Eye, EyeOff, Search, Trash2 } from "lucide-react";
import { useQueryClient } from "@tanstack/react-query";
import { useSetAtom } from "jotai";
import { toast } from "sonner";
import { getClient } from "@/lib/api/client";
import type { MenuComponents } from "@/components/shared/media-menu-items";
import { lidarrRemovalTargetAtom } from "@/lib/store/lidarr";
import {
  lidarrStateLabel,
  lidarrTrackProgress,
  useLidarrMatch,
  useLidarrStatus,
} from "@/lib/hooks/use-lidarr";

interface LidarrMenuSectionProps {
  components: MenuComponents;
  entityType: "artist" | "album" | "song";
  entityId: string | undefined;
  entityName?: string;
}

/**
 * A visually separated "Lidarr" group inside media menus. It only appears for
 * admins when the integration is enabled and the local entity is linked.
 *
 * These actions change Lidarr's monitoring/search state. They never delete
 * files; removal lands with the destructive milestone and gets its own dialog.
 */
export function LidarrMenuSection({
  components,
  entityType,
  entityId,
  entityName,
}: LidarrMenuSectionProps) {
  const { Item, Separator } = components;
  const { available, status } = useLidarrStatus();
  const { data, isLoading } = useLidarrMatch(entityType, entityId);
  const queryClient = useQueryClient();
  const setRemovalTarget = useSetAtom(lidarrRemovalTargetAtom);

  if (!available || !entityId || isLoading || !data?.matched) return null;

  const albumId = data.lidarrAlbumId;
  const artistId = data.lidarrArtistId;
  const monitored = Boolean(data.monitored);
  const isSong = entityType === "song";
  const progress = lidarrTrackProgress(data.trackFileCount, data.trackCount);
  const lidarrPath = status?.url
    ? albumId != null
      ? `${status.url}/album/${albumId}`
      : artistId != null
        ? `${status.url}/artist/${artistId}`
        : null
    : null;

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ["lidarrMatch"] });
    queryClient.invalidateQueries({ queryKey: ["lidarrStatus"] });
  };

  const toggleMonitoring = async () => {
    const client = getClient();
    if (!client) return;
    try {
      if (albumId != null) {
        await client.setLidarrAlbumsMonitored({
          albumIds: [albumId],
          monitored: !monitored,
        });
      } else if (artistId != null) {
        await client.setLidarrArtistsMonitored({
          artistIds: [artistId],
          monitored: !monitored,
        });
      }
      toast.success(
        monitored ? "Unmonitored in Lidarr" : "Monitoring in Lidarr",
      );
      invalidate();
    } catch (error) {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    }
  };

  const searchNow = async () => {
    const client = getClient();
    if (!client) return;
    try {
      if (albumId != null) {
        await client.lidarrCommand({
          kind: "albumSearch",
          artistId: null,
          albumIds: [albumId],
        });
      } else if (artistId != null) {
        await client.lidarrCommand({
          kind: "artistSearch",
          artistId,
          albumIds: [],
        });
      }
      toast.success("Search started in Lidarr");
    } catch (error) {
      toast.error(
        error instanceof Error ? error.message : "Lidarr request failed",
      );
    }
  };

  return (
    <>
      <Separator />
      <Item disabled>
        <span className="flex w-full items-center">
          <span className="flex h-4 w-4 items-center justify-center mr-2">
            <span className="h-2 w-2 rounded-full bg-primary" />
          </span>
          Lidarr · {lidarrStateLabel(data.state)}
          {progress ? (
            <span className="ml-auto text-xs text-muted-foreground">
              {progress}
            </span>
          ) : null}
        </span>
      </Item>
      <Item onClick={toggleMonitoring}>
        {monitored ? (
          <EyeOff className="w-4 h-4 mr-2" />
        ) : (
          <Eye className="w-4 h-4 mr-2" />
        )}
        {monitored ? "Unmonitor" : "Monitor"}
        {isSong ? " album in Lidarr" : " in Lidarr"}
      </Item>
      <Item onClick={searchNow}>
        <Search className="w-4 h-4 mr-2" />
        {isSong ? "Search album in Lidarr" : "Search now in Lidarr"}
      </Item>
      {lidarrPath && (
        <Item asChild>
          <a href={lidarrPath} target="_blank" rel="noopener noreferrer">
            <ExternalLink className="w-4 h-4 mr-2" />
            Open in Lidarr
          </a>
        </Item>
      )}
      <Separator />
      <Item
        onClick={() =>
          setRemovalTarget({
            entityType,
            entityId,
            entityName: entityName || "this item",
          })
        }
        className="text-destructive"
      >
        <Trash2 className="w-4 h-4 mr-2" />
        {entityType === "song" ? "Delete track file…" : "Remove from Lidarr…"}
      </Item>
    </>
  );
}
