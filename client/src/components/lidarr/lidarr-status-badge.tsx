import { AudioLines, CheckCircle2, CircleSlash, Loader2 } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import {
  lidarrStateLabel,
  lidarrTrackProgress,
  useLidarrMatch,
  useLidarrStatus,
} from "@/lib/hooks/use-lidarr";

interface LidarrStatusBadgeProps {
  entityType: "artist" | "album" | "song";
  entityId: string | undefined;
  className?: string;
}

/**
 * Read-only Lidarr status chip for library detail headers. Renders nothing
 * unless the integration is enabled, the current user is an admin, and the
 * entity is actually linked to Lidarr.
 */
export function LidarrStatusBadge({
  entityType,
  entityId,
  className,
}: LidarrStatusBadgeProps) {
  const { available, isLoading: statusLoading } = useLidarrStatus();
  const { data, isLoading } = useLidarrMatch(entityType, entityId);

  if (!available || !entityId) return null;
  if (isLoading || statusLoading) {
    return (
      <Badge variant="outline" className={className}>
        <Loader2 className="w-3 h-3 animate-spin" />
        Lidarr
      </Badge>
    );
  }
  if (!data?.matched) return null;

  const label = lidarrStateLabel(data.state);
  const progress = lidarrTrackProgress(data.trackFileCount, data.trackCount);
  const title = [
    `Lidarr: ${label}`,
    progress,
    data.matchType === "path" ? "Matched by file path" : "Matched by name",
  ]
    .filter(Boolean)
    .join(" · ");

  const Icon =
    data.state === "complete"
      ? CheckCircle2
      : data.state === "unmonitored"
        ? CircleSlash
        : AudioLines;

  return (
    <Badge
      variant={data.state === "unmonitored" ? "secondary" : "outline"}
      className={className}
      title={title}
    >
      <Icon className="w-3 h-3" />
      Lidarr · {label}
    </Badge>
  );
}
