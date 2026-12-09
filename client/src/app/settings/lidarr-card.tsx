import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Check, ExternalLink, Loader2, PlugZap, Radio, X } from "lucide-react";
import { toast } from "sonner";
import { getClient } from "@/lib/api/client";
import { useLidarrStatus } from "@/lib/hooks/use-lidarr";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { Separator } from "@/components/ui/separator";
import { Switch } from "@/components/ui/switch";

const UNCONFIGURED_PROFILE = "0";

interface LidarrForm {
  enabled: boolean;
  url: string;
  apiKey: string;
  pathLidarrPrefix: string;
  pathFerrotunePrefix: string;
  rootFolder: string;
  qualityProfileId: string;
  metadataProfileId: string;
  monitorNewItems: string;
  addImportListExclusion: boolean;
}

const EMPTY_FORM: LidarrForm = {
  enabled: false,
  url: "",
  apiKey: "",
  pathLidarrPrefix: "",
  pathFerrotunePrefix: "",
  rootFolder: "",
  qualityProfileId: UNCONFIGURED_PROFILE,
  metadataProfileId: UNCONFIGURED_PROFILE,
  monitorNewItems: "none",
  addImportListExclusion: false,
};

export function LidarrCard() {
  const queryClient = useQueryClient();
  const { status, isLoading } = useLidarrStatus();
  const [form, setForm] = useState<LidarrForm>(EMPTY_FORM);
  const [clearApiKey, setClearApiKey] = useState(false);
  const loadedRef = useRef(false);
  const [testResult, setTestResult] = useState<{
    ok: boolean;
    message: string;
  } | null>(null);
  const [mappingResult, setMappingResult] = useState<string | null>(null);

  // Hydrate the form once per mount from the current server state. Later
  // refetches must not overwrite what the admin is editing.
  useEffect(() => {
    if (!status || loadedRef.current) return;
    loadedRef.current = true;
    setForm({
      enabled: status.enabled,
      url: status.url,
      apiKey: "",
      pathLidarrPrefix: status.pathLidarrPrefix,
      pathFerrotunePrefix: status.pathFerrotunePrefix,
      rootFolder: status.rootFolder,
      qualityProfileId: String(status.qualityProfileId),
      metadataProfileId: String(status.metadataProfileId),
      monitorNewItems: status.monitorNewItems || "none",
      addImportListExclusion: status.addImportListExclusion,
    });
  }, [status]);

  const profilesQuery = useQuery({
    queryKey: ["lidarrProfiles", status?.url, status?.hasApiKey],
    queryFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.getLidarrProfiles();
    },
    enabled: Boolean(status?.configured),
    staleTime: 5 * 60 * 1000,
    retry: false,
  });

  const invalidateLidarr = () => {
    queryClient.invalidateQueries({ queryKey: ["lidarrStatus"] });
    queryClient.invalidateQueries({ queryKey: ["lidarrMatch"] });
    queryClient.invalidateQueries({ queryKey: ["lidarrProfiles"] });
  };

  const saveMutation = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      const profileId = Number.parseInt(form.qualityProfileId, 10);
      const metadataProfileId = Number.parseInt(form.metadataProfileId, 10);
      return client.updateLidarrConfig({
        enabled: form.enabled,
        url: form.url.trim(),
        apiKey: clearApiKey || form.apiKey.trim() ? form.apiKey.trim() : null,
        pathLidarrPrefix: form.pathLidarrPrefix.trim(),
        pathFerrotunePrefix: form.pathFerrotunePrefix.trim(),
        rootFolder: form.rootFolder.trim(),
        qualityProfileId: Number.isFinite(profileId) ? profileId : 0,
        metadataProfileId: Number.isFinite(metadataProfileId)
          ? metadataProfileId
          : 0,
        monitorNewItems: form.monitorNewItems,
        addImportListExclusion: form.addImportListExclusion,
      });
    },
    onSuccess: () => {
      toast.success("Lidarr settings saved");
      setForm((current) => ({ ...current, apiKey: "" }));
      setClearApiKey(false);
      setTestResult(null);
      setMappingResult(null);
      invalidateLidarr();
    },
    onError: (error) => {
      toast.error(
        error instanceof Error
          ? error.message
          : "Failed to save Lidarr settings",
      );
    },
  });

  const testMutation = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.testLidarr({
        url: form.url.trim(),
        apiKey: form.apiKey.trim() || null,
      });
    },
    onSuccess: (result) => {
      setTestResult({
        ok: result.ok,
        message: result.ok
          ? `Connected to Lidarr ${result.version ?? ""}`.trim()
          : result.error || "Could not reach Lidarr",
      });
    },
    onError: (error) => {
      setTestResult({
        ok: false,
        message:
          error instanceof Error ? error.message : "Could not reach Lidarr",
      });
    },
  });

  const testMappingMutation = useMutation({
    mutationFn: async () => {
      const client = getClient();
      if (!client) throw new Error("Not connected");
      return client.testLidarrMapping({
        pathLidarrPrefix: form.pathLidarrPrefix.trim(),
        pathFerrotunePrefix: form.pathFerrotunePrefix.trim(),
      });
    },
    onSuccess: (result) => {
      setMappingResult(
        result.sampled === 0
          ? "No Lidarr track files to sample yet. Add an artist in Lidarr first."
          : `${result.matched} of ${result.sampled} sampled Lidarr files match songs in your library.`,
      );
    },
    onError: (error) => {
      setMappingResult(
        error instanceof Error ? error.message : "Could not test path mapping",
      );
    },
  });

  const profiles = profilesQuery.data;
  const qualityProfiles = profiles?.qualityProfiles ?? [];
  const metadataProfiles = profiles?.metadataProfiles ?? [];
  const rootFolders = profiles?.rootFolders ?? [];
  const canTest = Boolean(
    form.url.trim() && (form.apiKey.trim() || status?.hasApiKey),
  );

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <Radio className="w-5 h-5" />
          Lidarr
        </CardTitle>
        <CardDescription>
          Optionally connect Lidarr to search for music you do not own, request
          releases, and manage monitoring. Ferrotune keeps working normally when
          this is disabled.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-5">
        <div className="flex items-center justify-between gap-4 rounded-lg bg-muted/40 p-3">
          <div className="min-w-0">
            <p className="font-medium">Enable Lidarr integration</p>
            <p className="text-sm text-muted-foreground">
              Adds an admin-only Lidarr tab to search and Lidarr actions to
              artist and album menus.
            </p>
          </div>
          <Switch
            checked={form.enabled}
            onCheckedChange={(enabled) =>
              setForm((current) => ({ ...current, enabled }))
            }
            aria-label="Enable Lidarr integration"
          />
        </div>

        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="lidarr-url">Lidarr URL</Label>
            <Input
              id="lidarr-url"
              value={form.url}
              onChange={(event) =>
                setForm((current) => ({ ...current, url: event.target.value }))
              }
              placeholder="http://lidarr:8686"
              autoComplete="off"
              spellCheck={false}
            />
            <p className="text-xs text-muted-foreground">
              Reachable from the Ferrotune server, not from your browser.
            </p>
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="lidarr-api-key">API key</Label>
            <Input
              id="lidarr-api-key"
              type="password"
              value={form.apiKey}
              onChange={(event) =>
                setForm((current) => ({
                  ...current,
                  apiKey: event.target.value,
                }))
              }
              placeholder={
                status?.hasApiKey
                  ? "Stored key (leave blank to keep)"
                  : "Lidarr API key"
              }
              autoComplete="new-password"
            />
            {status?.hasApiKey && (
              <button
                type="button"
                className="text-xs text-muted-foreground underline underline-offset-2 hover:text-foreground"
                onClick={() => {
                  setClearApiKey(true);
                  setForm((current) => ({ ...current, apiKey: "" }));
                }}
              >
                {clearApiKey
                  ? "Stored key will be cleared on save"
                  : "Clear stored key"}
              </button>
            )}
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => testMutation.mutate()}
            disabled={!canTest || testMutation.isPending}
          >
            {testMutation.isPending ? (
              <Loader2 className="w-4 h-4 mr-1.5 animate-spin" />
            ) : (
              <PlugZap className="w-4 h-4 mr-1.5" />
            )}
            Test connection
          </Button>
          {testResult && (
            <span
              className={`inline-flex items-center gap-1.5 text-sm ${
                testResult.ok
                  ? "text-green-600 dark:text-green-400"
                  : "text-destructive"
              }`}
            >
              {testResult.ok ? (
                <Check className="w-4 h-4" />
              ) : (
                <X className="w-4 h-4" />
              )}
              {testResult.message}
            </span>
          )}
          {status?.connected && !testResult && (
            <span className="inline-flex items-center gap-1.5 text-sm text-muted-foreground">
              <Check className="w-4 h-4 text-green-600 dark:text-green-400" />
              Connected{status.version ? ` · Lidarr ${status.version}` : ""}
            </span>
          )}
        </div>

        {status?.error && (
          <p className="rounded-md bg-destructive/10 px-3 py-2 text-sm text-destructive">
            {status.error}
          </p>
        )}

        <Separator />

        <div className="space-y-4">
          <div>
            <h3 className="font-medium">Defaults for new artists</h3>
            <p className="text-sm text-muted-foreground">
              Used when adding an artist from the Lidarr search tab.
            </p>
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label>Root folder</Label>
              <Select
                value={form.rootFolder || undefined}
                onValueChange={(rootFolder) =>
                  setForm((current) => ({ ...current, rootFolder }))
                }
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="Select a Lidarr root folder" />
                </SelectTrigger>
                <SelectContent>
                  {rootFolders.map((folder) => (
                    <SelectItem key={folder.id} value={folder.path}>
                      {folder.path}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
            <div className="space-y-1.5">
              <Label>Quality profile</Label>
              <Select
                value={form.qualityProfileId}
                onValueChange={(qualityProfileId) =>
                  setForm((current) => ({ ...current, qualityProfileId }))
                }
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="Select a quality profile" />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value={UNCONFIGURED_PROFILE}>
                    Not configured
                  </SelectItem>
                  {qualityProfiles.map((profile) => (
                    <SelectItem key={profile.id} value={String(profile.id)}>
                      {profile.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
            <div className="space-y-1.5">
              <Label>Metadata profile</Label>
              <Select
                value={form.metadataProfileId}
                onValueChange={(metadataProfileId) =>
                  setForm((current) => ({ ...current, metadataProfileId }))
                }
              >
                <SelectTrigger className="w-full">
                  <SelectValue placeholder="Select a metadata profile" />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value={UNCONFIGURED_PROFILE}>
                    Not configured
                  </SelectItem>
                  {metadataProfiles.map((profile) => (
                    <SelectItem key={profile.id} value={String(profile.id)}>
                      {profile.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
            <div className="space-y-1.5">
              <Label>Future releases</Label>
              <Select
                value={form.monitorNewItems}
                onValueChange={(monitorNewItems) =>
                  setForm((current) => ({ ...current, monitorNewItems }))
                }
              >
                <SelectTrigger className="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="none">
                    Do not monitor new releases
                  </SelectItem>
                  <SelectItem value="all">Monitor all new releases</SelectItem>
                  <SelectItem value="new">Monitor new albums only</SelectItem>
                </SelectContent>
              </Select>
            </div>
          </div>
          <div className="flex items-center justify-between gap-4 rounded-lg bg-muted/40 p-3">
            <div>
              <p className="font-medium">
                Add removed artists to import list exclusions
              </p>
              <p className="text-sm text-muted-foreground">
                Prevents Lidarr import lists from adding an artist back after it
                is removed from Ferrotune.
              </p>
            </div>
            <Switch
              checked={form.addImportListExclusion}
              onCheckedChange={(addImportListExclusion) =>
                setForm((current) => ({ ...current, addImportListExclusion }))
              }
              aria-label="Add removed artists to import list exclusions"
            />
          </div>
          {status?.configured && profilesQuery.isError && (
            <p className="text-sm text-destructive">
              Could not load Lidarr profiles. Check the URL and API key, then
              save.
            </p>
          )}
          {!status?.configured && (
            <p className="text-sm text-muted-foreground">
              Save the URL and API key once to load profiles and root folders.
            </p>
          )}
          {profilesQuery.isFetching && (
            <p className="inline-flex items-center gap-2 text-sm text-muted-foreground">
              <Loader2 className="w-3.5 h-3.5 animate-spin" />
              Loading Lidarr profiles…
            </p>
          )}
        </div>

        <Separator />

        <div className="space-y-3">
          <div>
            <h3 className="font-medium">Path mapping</h3>
            <p className="text-sm text-muted-foreground">
              Lidarr and Ferrotune may see the same files under different
              container paths. Path matching is the most reliable link between
              the two libraries.
            </p>
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="lidarr-prefix">Lidarr path prefix</Label>
              <Input
                id="lidarr-prefix"
                value={form.pathLidarrPrefix}
                onChange={(event) =>
                  setForm((current) => ({
                    ...current,
                    pathLidarrPrefix: event.target.value,
                  }))
                }
                placeholder="/data/media/music"
                spellCheck={false}
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="ferrotune-prefix">Ferrotune path prefix</Label>
              <Input
                id="ferrotune-prefix"
                value={form.pathFerrotunePrefix}
                onChange={(event) =>
                  setForm((current) => ({
                    ...current,
                    pathFerrotunePrefix: event.target.value,
                  }))
                }
                placeholder="/data"
                spellCheck={false}
              />
            </div>
          </div>
          <p className="text-xs text-muted-foreground">
            Example: Lidarr path{" "}
            <code>/data/media/music/Artist/Album/01.flac</code> becomes{" "}
            <code>/data/Artist/Album/01.flac</code> with these prefixes. Leave
            both empty when both services see identical paths.
          </p>
          <div className="flex flex-wrap items-center gap-3">
            <Button
              type="button"
              size="sm"
              variant="outline"
              onClick={() => testMappingMutation.mutate()}
              disabled={!status?.configured || testMappingMutation.isPending}
            >
              {testMappingMutation.isPending ? (
                <Loader2 className="mr-1.5 h-4 w-4 animate-spin" />
              ) : (
                <Radio className="mr-1.5 h-4 w-4" />
              )}
              Test mapping
            </Button>
            {mappingResult && (
              <span className="text-sm text-muted-foreground">
                {mappingResult}
              </span>
            )}
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <Button
            type="button"
            onClick={() => saveMutation.mutate()}
            disabled={saveMutation.isPending || isLoading}
          >
            {saveMutation.isPending && (
              <Loader2 className="w-4 h-4 mr-1.5 animate-spin" />
            )}
            Save Lidarr settings
          </Button>
          {status?.url && (
            <Button variant="outline" size="sm" asChild>
              <a
                href={status.url}
                target="_blank"
                rel="noopener noreferrer"
                className="gap-1.5"
              >
                Open Lidarr
                <ExternalLink className="w-3.5 h-3.5" />
              </a>
            </Button>
          )}
        </div>

        <p className="text-xs text-muted-foreground">
          Lidarr imports are picked up by Ferrotune&apos;s library watcher when
          the destination folder has watching enabled. Otherwise run a scan
          after an import.
        </p>
      </CardContent>
    </Card>
  );
}
