import { useAtomValue } from "jotai";
import { useQuery } from "@tanstack/react-query";
import { getClient } from "@/lib/api/client";
import { useCurrentUser } from "@/lib/hooks/use-current-user";
import { useOfflineModeState } from "@/lib/hooks/use-offline-mode";
import { accountKey, serverConnectionAtom } from "@/lib/store/auth";
import type { LidarrMatchResponse } from "@/lib/api/generated/LidarrMatchResponse";
import type { LidarrStatusResponse } from "@/lib/api/generated/LidarrStatusResponse";

const LIDARR_STATUS_STALE_MS = 30_000;
const LIDARR_MATCH_STALE_MS = 30_000;

/**
 * Admin-only Lidarr feature gate and connection state.
 *
 * Non-admins never issue a request: the integration is completely hidden for
 * them. Offline mode also skips it because Lidarr is a server-side feature.
 */
export function useLidarrStatus() {
  const { isAdmin } = useCurrentUser();
  const isOffline = useOfflineModeState();
  const connection = useAtomValue(serverConnectionAtom);
  const currentAccountKey = connection ? accountKey(connection) : null;

  const query = useQuery<LidarrStatusResponse>({
    queryKey: ["lidarrStatus", currentAccountKey],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.getLidarrStatus();
    },
    enabled: isAdmin && !isOffline && currentAccountKey !== null,
    staleTime: LIDARR_STATUS_STALE_MS,
    retry: false,
  });

  const status = query.data ?? null;
  return {
    isAdmin,
    status,
    available: Boolean(isAdmin && status?.available),
    isLoading: query.isLoading,
    error: query.error,
    refetch: query.refetch,
  };
}

export function useLidarrMatch(
  entityType: "artist" | "album" | "song",
  entityId: string | undefined,
) {
  const { available } = useLidarrStatus();

  return useQuery<LidarrMatchResponse>({
    queryKey: ["lidarrMatch", entityType, entityId],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.getLidarrMatch({ entityType, id: entityId! });
    },
    enabled: available && Boolean(entityId),
    staleTime: LIDARR_MATCH_STALE_MS,
    retry: false,
  });
}

export function lidarrStateLabel(state: string | null | undefined): string {
  switch (state) {
    case "complete":
      return "Complete";
    case "partial":
      return "Partial";
    case "missing":
      return "Missing";
    case "unmonitored":
      return "Unmonitored";
    default:
      return "In Lidarr";
  }
}

export function lidarrTrackProgress(
  trackFileCount: number | null | undefined,
  trackCount: number | null | undefined,
): string | null {
  if (trackCount == null || trackCount <= 0) return null;
  return `${trackFileCount ?? 0}/${trackCount} tracks`;
}
