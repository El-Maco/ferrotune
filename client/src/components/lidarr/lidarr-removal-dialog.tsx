import { useEffect, useRef, useState } from "react";
import { useAtom } from "jotai";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useLocation, useNavigate } from "react-router-dom";
import {
  AlertTriangle,
  Disc3,
  Loader2,
  Music2,
  Trash2,
  UserRound,
} from "lucide-react";
import { toast } from "sonner";
import { getClient } from "@/lib/api/client";
import type { LidarrFileAction } from "@/lib/api/generated/LidarrFileAction";
import type { LidarrRemovalResponse } from "@/lib/api/generated/LidarrRemovalResponse";
import {
  lidarrRemovalTargetAtom,
  type LidarrRemovalTarget,
} from "@/lib/store/lidarr";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Separator } from "@/components/ui/separator";
import { formatFileSize } from "@/lib/utils/format";
import { cn } from "@/lib/utils";

const RECYCLE_EXPLANATION =
  "Files are hidden from the library now and permanently deleted after the 30-day recycle-bin window.";

function entityIcon(entityType: "artist" | "album" | "song") {
  switch (entityType) {
    case "artist":
      return UserRound;
    case "album":
      return Disc3;
    default:
      return Music2;
  }
}

function actionLabel(entityType: "artist" | "album" | "song"): string {
  switch (entityType) {
    case "artist":
      return "Remove artist";
    case "album":
      return "Remove album";
    default:
      return "Delete track file";
  }
}

export function LidarrRemovalDialogHost() {
  const [target, setTarget] = useAtom(lidarrRemovalTargetAtom);

  return (
    <Dialog
      open={Boolean(target)}
      onOpenChange={(open) => {
        if (!open) setTarget(null);
      }}
    >
      {target && (
        <LidarrRemovalDialogBody
          target={target}
          onClose={() => setTarget(null)}
        />
      )}
    </Dialog>
  );
}

function LidarrRemovalDialogBody({
  target,
  onClose,
}: {
  target: LidarrRemovalTarget;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const previewQuery = useQuery({
    queryKey: ["lidarrRemovalPreview", target.entityType, target.entityId],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.getLidarrRemovalPreview({
        entityType: target.entityType,
        id: target.entityId,
      });
    },
    staleTime: 15_000,
    retry: false,
  });

  const preview = previewQuery.data;
  const isSong = target.entityType === "song";
  const [removeFromLidarr, setRemoveFromLidarr] = useState(true);
  const [deleteFiles, setDeleteFiles] = useState(true);
  const [fileAction, setFileAction] = useState<LidarrFileAction>("recycle");
  const [unmonitorAlbum, setUnmonitorAlbum] = useState(true);
  const [addToExclusion, setAddToExclusion] = useState(false);
  const hydratedPreviewRef = useRef<string | null>(null);

  // Defaults are stable per opened entity. The exclusion checkbox follows the
  // server preference until the admin touches it.
  useEffect(() => {
    const key = `${target.entityType}:${target.entityId}`;
    if (!preview || hydratedPreviewRef.current === key) return;
    hydratedPreviewRef.current = key;
    setRemoveFromLidarr(preview.canRemoveFromLidarr);
    setDeleteFiles(preview.canDeleteFiles);
    setFileAction("recycle");
    setUnmonitorAlbum(true);
    setAddToExclusion(preview.defaultAddImportListExclusion);
  }, [preview, target.entityId, target.entityType]);

  const deleteAllowed = Boolean(preview?.canDeleteFiles);
  const removeAllowed = Boolean(preview?.canRemoveFromLidarr);
  const permanentAllowed = Boolean(preview?.permanentDeleteAllowed);
  const albumUnmonitorAvailable = preview?.lidarrAlbumId != null;
  const effectiveDelete = isSong
    ? deleteAllowed && deleteFiles
    : deleteAllowed && removeFromLidarr && deleteFiles;
  const fileActionToSend: LidarrFileAction = effectiveDelete
    ? fileAction
    : "keep";
  const canSubmit = Boolean(
    preview &&
    !previewQuery.isLoading &&
    (isSong
      ? effectiveDelete || (unmonitorAlbum && albumUnmonitorAvailable)
      : removeFromLidarr || effectiveDelete) &&
    (fileActionToSend !== "permanent" || permanentAllowed),
  );

  const removeMutation = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.removeLidarrEntity({
        entityType: target.entityType,
        id: target.entityId,
        removeFromLidarr: isSong ? false : removeFromLidarr,
        fileAction: fileActionToSend,
        addImportListExclusion:
          !isSong && removeFromLidarr ? addToExclusion : false,
        unmonitorAlbum: isSong ? unmonitorAlbum : false,
      });
    },
    onSuccess: (result: LidarrRemovalResponse) => {
      if (result.success) {
        toast.success(result.message);
      } else {
        toast.error(result.message, {
          description: result.errors.slice(0, 3).join("\n"),
        });
      }
      const removedLocally =
        fileActionToSend !== "keep" && target.entityType !== "song";
      if (removedLocally) {
        const search = new URLSearchParams(location.search);
        const currentId = search.get("id");
        if (currentId === target.entityId) {
          navigate(
            target.entityType === "album"
              ? "/library/albums"
              : "/library/artists",
          );
        }
      }
      // Destructive change: refresh everything rather than trying to track
      // every derived list that may contain this artist/album/song.
      queryClient.invalidateQueries();
      onClose();
    },
    onError: (error) => {
      toast.error(
        error instanceof Error ? error.message : "Lidarr removal failed",
      );
    },
  });

  const Icon = entityIcon(target.entityType);
  const title = preview?.entityName || target.entityName;
  const summary = preview
    ? `${preview.localSongCount} track${
        preview.localSongCount === 1 ? "" : "s"
      } · ${formatFileSize(preview.localSizeBytes)}`
    : null;

  return (
    <DialogContent className="sm:max-w-lg">
      <DialogHeader>
        <DialogTitle className="flex items-center gap-2">
          <Icon className="h-5 w-5" />
          {actionLabel(target.entityType)} “{title}”?
        </DialogTitle>
        <DialogDescription>
          {isSong
            ? "This deletes the track file. Lidarr has no per-track removal, so unmonitoring the album prevents it from being downloaded again."
            : "Choose whether to remove the Lidarr record, delete the local files, or both."}
        </DialogDescription>
      </DialogHeader>

      {previewQuery.isLoading ? (
        <div className="flex items-center justify-center py-10">
          <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
        </div>
      ) : previewQuery.isError || !preview ? (
        <div className="rounded-md bg-destructive/10 px-3 py-2 text-sm text-destructive">
          {previewQuery.error instanceof Error
            ? previewQuery.error.message
            : "Could not load the removal preview."}
        </div>
      ) : !preview.matched ? (
        <div className="rounded-md bg-muted px-3 py-2 text-sm text-muted-foreground">
          This item is not linked to Lidarr.
        </div>
      ) : (
        <div className="space-y-4">
          <div className="flex flex-wrap items-center gap-2">
            <Badge variant="outline">
              {preview.matchType === "path"
                ? "Matched by file path"
                : "Matched by name"}
            </Badge>
            {summary && (
              <span className="text-sm text-muted-foreground">{summary}</span>
            )}
            {preview.albumMayBeReadded && (
              <Badge variant="secondary">Lidarr may re-add the album</Badge>
            )}
          </div>

          {!isSong && (
            <label className="flex items-start gap-3 rounded-lg border p-3">
              <Checkbox
                checked={removeFromLidarr}
                disabled={!removeAllowed}
                onCheckedChange={(checked) =>
                  setRemoveFromLidarr(checked === true)
                }
                aria-label="Remove from Lidarr"
              />
              <span className="space-y-1">
                <span className="block text-sm font-medium">
                  Remove from Lidarr
                </span>
                <span className="block text-xs text-muted-foreground">
                  Removes the artist/album record and its monitoring. Lidarr
                  never deletes files here.
                </span>
              </span>
            </label>
          )}

          {(!isSong ? removeFromLidarr : true) && (
            <div className="space-y-3 rounded-lg border p-3">
              <label
                className={cn(
                  "flex items-start gap-3",
                  !deleteAllowed && "opacity-60",
                )}
              >
                <Checkbox
                  checked={isSong ? effectiveDelete : deleteFiles}
                  disabled={!deleteAllowed || isSong}
                  onCheckedChange={(checked) =>
                    setDeleteFiles(checked === true)
                  }
                  aria-label="Delete files from disk"
                />
                <span className="space-y-1">
                  <span className="block text-sm font-medium">
                    {isSong ? "Delete track file" : "Delete files from disk"}
                  </span>
                  <span className="block text-xs text-muted-foreground">
                    {preview.fileDeletionBlockedReason || RECYCLE_EXPLANATION}
                  </span>
                </span>
              </label>

              {effectiveDelete && (
                <div className="flex flex-wrap gap-2 pl-7">
                  <Button
                    type="button"
                    size="sm"
                    variant={fileAction === "recycle" ? "default" : "outline"}
                    onClick={() => setFileAction("recycle")}
                  >
                    Move to recycle bin
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant={
                      fileAction === "permanent" ? "destructive" : "outline"
                    }
                    disabled={!permanentAllowed}
                    onClick={() => setFileAction("permanent")}
                    title={
                      permanentAllowed
                        ? undefined
                        : "Enable 'Allow file deletion' in server settings first"
                    }
                  >
                    Delete permanently
                  </Button>
                </div>
              )}
            </div>
          )}

          {isSong && (
            <label className="flex items-start gap-3 rounded-lg border p-3">
              <Checkbox
                checked={unmonitorAlbum}
                onCheckedChange={(checked) =>
                  setUnmonitorAlbum(checked === true)
                }
                aria-label="Also unmonitor this album in Lidarr"
              />
              <span className="space-y-1">
                <span className="block text-sm font-medium">
                  Also unmonitor this album in Lidarr
                </span>
                <span className="block text-xs text-muted-foreground">
                  Recommended. Otherwise Lidarr may download the missing track
                  again.
                </span>
              </span>
            </label>
          )}

          {!isSong && removeFromLidarr && (
            <label className="flex items-start gap-3 rounded-lg border p-3">
              <Checkbox
                checked={addToExclusion}
                onCheckedChange={(checked) =>
                  setAddToExclusion(checked === true)
                }
                aria-label="Add to Lidarr import list exclusions"
              />
              <span className="space-y-1">
                <span className="block text-sm font-medium">
                  Add to Lidarr import list exclusions
                </span>
                <span className="block text-xs text-muted-foreground">
                  Stops import lists from adding this back after removal.
                </span>
              </span>
            </label>
          )}

          {preview.albumMayBeReadded && (
            <div className="flex gap-2 rounded-md bg-amber-500/10 px-3 py-2 text-sm text-amber-800 dark:text-amber-300">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              <span>
                Lidarr may re-create this album as unmonitored on its next
                artist refresh. With files deleted it will not be downloaded
                again; unmonitor instead if you want to keep it listed.
              </span>
            </div>
          )}

          {!deleteAllowed && preview.fileDeletionBlockedReason && (
            <p className="text-xs text-muted-foreground">
              File deletion is unavailable until the path mapping is fixed.
            </p>
          )}

          <Separator />

          <DialogFooter>
            <Button variant="outline" onClick={onClose}>
              Cancel
            </Button>
            <Button
              variant="destructive"
              disabled={!canSubmit || removeMutation.isPending}
              onClick={() => removeMutation.mutate()}
            >
              {removeMutation.isPending ? (
                <Loader2 className="mr-1.5 h-4 w-4 animate-spin" />
              ) : (
                <Trash2 className="mr-1.5 h-4 w-4" />
              )}
              {actionLabel(target.entityType)}
            </Button>
          </DialogFooter>
        </div>
      )}
    </DialogContent>
  );
}
