import { useState } from "react";
import {
  Search,
  X,
  ArrowUpDown,
  ArrowUp,
  ArrowDown,
  Columns,
  Grid,
  List,
  Check,
  MoreHorizontal,
  SlidersHorizontal,
  Shuffle,
  Pencil,
  Trash2,
  RefreshCw,
  Plus,
} from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
  DropdownMenuCheckboxItem,
  DropdownMenuLabel,
} from "@/components/ui/dropdown-menu";
import {
  AdvancedFilterDialog,
  ActiveFilterBadges,
} from "@/components/shared/advanced-filter-dialog";
import {
  DrawerMenu,
  DrawerMenuItem,
  DrawerMenuSeparator,
  DrawerMenuCollapsible,
  DrawerMenuCollapsibleTrigger,
  DrawerMenuCollapsibleContent,
  DrawerMenuCheckboxItem,
  DrawerMenuLabel,
} from "@/components/shared/drawer-menu";
import { hapticSelection, hapticTap, hapticToggle } from "@/lib/utils/haptic";
import type {
  SortField,
  SortDirection,
  ColumnVisibility,
  ViewMode,
} from "@/lib/store/ui";

export interface SortConfig {
  field: SortField;
  direction: SortDirection;
}

const sortOptions: { value: SortField; label: string }[] = [
  { value: "recommended", label: "Recommended" },
  { value: "custom", label: "Custom" },
  { value: "trackNumber", label: "Track Number" },
  { value: "name", label: "Title" },
  { value: "artist", label: "Artist" },
  { value: "album", label: "Album" },
  { value: "year", label: "Year" },
  { value: "genre", label: "Genre" },
  { value: "dateAdded", label: "Date Added" },
  { value: "addedToPlaylist", label: "Added to Playlist" },
  { value: "playCount", label: "Play Count" },
  { value: "playStarts", label: "Play Starts" },
  { value: "listeningTime", label: "Listening Time" },
  { value: "recentPlays", label: "Recent Plays (30 days)" },
  { value: "recentListeningTime", label: "Recent Listening Time (30 days)" },
  { value: "likes", label: "Likes" },
  { value: "lastPlayed", label: "Last Played" },
  { value: "duration", label: "Duration" },
  { value: "bitRate", label: "Bit Rate" },
  { value: "format", label: "Format" },
  { value: "starred", label: "Favorited" },
  { value: "rating", label: "Rating" },
];

const columnOptions: { key: keyof ColumnVisibility; label: string }[] = [
  { key: "trackNumber", label: "Track Number" },
  { key: "artist", label: "Artist" },
  { key: "album", label: "Album" },
  { key: "duration", label: "Duration" },
  { key: "playCount", label: "Play Count" },
  { key: "playStarts", label: "Play Starts" },
  { key: "listeningTime", label: "Listening Time" },
  { key: "likes", label: "Likes" },
  { key: "dateAdded", label: "Date Added" },
  { key: "lastPlayed", label: "Last Played" },
  { key: "year", label: "Year" },
  { key: "starred", label: "Favorited" },
  { key: "genre", label: "Genre" },
  { key: "bitRate", label: "Bit Rate" },
  { key: "format", label: "Format" },
  { key: "rating", label: "Rating" },
];

interface SortOptionVisibility {
  options?: { value: SortField; label: string }[];
  showRecommendedSort?: boolean;
  showCustomSort?: boolean;
  showTrackNumber?: boolean;
  showAddedToPlaylist?: boolean;
}

function getVisibleSortOptions({
  options = sortOptions,
  showRecommendedSort = false,
  showCustomSort = false,
  showTrackNumber = false,
  showAddedToPlaylist = false,
}: SortOptionVisibility) {
  return options.filter(
    (option) =>
      (showRecommendedSort || option.value !== "recommended") &&
      (showCustomSort || option.value !== "custom") &&
      (showTrackNumber || option.value !== "trackNumber") &&
      (showAddedToPlaylist || option.value !== "addedToPlaylist"),
  );
}

interface SongListToolbarProps {
  // Filter
  filter: string;
  onFilterChange: (filter: string) => void;
  filterPlaceholder?: string;

  // Sort
  sortConfig: SortConfig;
  onSortChange: (config: SortConfig) => void;

  // Columns (only shown in list view)
  columnVisibility: ColumnVisibility;
  onColumnVisibilityChange: (visibility: ColumnVisibility) => void;

  // View mode
  viewMode: ViewMode;
  onViewModeChange: (mode: ViewMode) => void;

  // Optional: hide certain controls
  showFilter?: boolean;
  showSort?: boolean;
  showColumns?: boolean;
  showViewMode?: boolean;
  showAdvancedFilters?: boolean;
  /** Show the "Recommended" sort option (for generated/recommended lists) */
  showRecommendedSort?: boolean;
  /** Show the "Custom" sort option (for playlist reordering) */
  showCustomSort?: boolean;
  /** Show "Track Number" sort option (for album views) */
  showTrackNumber?: boolean;
  /** Show the "Added to Playlist" sort option (for playlist views) */
  showAddedToPlaylist?: boolean;
  /** Override the available sort options for non-song lists that reuse this toolbar styling. */
  sortOptionsOverride?: { value: SortField; label: string }[];
}

export function SongListToolbar({
  filter,
  onFilterChange,
  filterPlaceholder = "Filter...",
  sortConfig,
  onSortChange,
  columnVisibility,
  onColumnVisibilityChange,
  viewMode,
  onViewModeChange,
  showFilter = true,
  showSort = true,
  showColumns = true,
  showViewMode = true,
  showAdvancedFilters = false,
  showRecommendedSort = false,
  showCustomSort = false,
  showTrackNumber = false,
  showAddedToPlaylist = false,
  sortOptionsOverride,
}: SongListToolbarProps) {
  const handleSort = (field: SortField) => {
    // For "custom" sort (playlist order), don't toggle direction - always use ascending
    // as it represents the natural playlist order
    if (field === "custom") {
      hapticSelection();
      onSortChange({ field, direction: "asc" });
      return;
    }

    hapticSelection();
    if (sortConfig.field === field) {
      onSortChange({
        field,
        direction: sortConfig.direction === "asc" ? "desc" : "asc",
      });
    } else {
      onSortChange({ field, direction: "asc" });
    }
  };

  const toggleColumn = (key: keyof ColumnVisibility) => {
    hapticToggle();
    onColumnVisibilityChange({
      ...columnVisibility,
      [key]: !columnVisibility[key],
    });
  };

  const SortIcon = sortConfig.direction === "asc" ? ArrowUp : ArrowDown;

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-center gap-2">
        {/* Search filter */}
        {showFilter && (
          <div className="flex-1 max-w-xs relative">
            <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
            <Input
              type="text"
              placeholder={filterPlaceholder}
              value={filter}
              onChange={(e) => onFilterChange(e.target.value)}
              className="pl-9 pr-8 h-9 bg-secondary border-0 rounded-full"
              aria-label="Filter items"
            />
            {filter && (
              <Button
                variant="ghost"
                size="icon"
                className="absolute right-1 top-1/2 -translate-y-1/2 h-7 w-7"
                onClick={() => {
                  hapticTap();
                  onFilterChange("");
                }}
                aria-label="Clear filter"
              >
                <X className="w-3 h-3" />
              </Button>
            )}
          </div>
        )}

        {/* Sort dropdown */}
        {showSort && (
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <Button
                variant="ghost"
                size="icon"
                className="h-8 w-8"
                aria-label="Sort options"
              >
                <ArrowUpDown className="w-4 h-4" />
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-48">
              <DropdownMenuLabel>Sort by</DropdownMenuLabel>
              <DropdownMenuSeparator />
              {getVisibleSortOptions({
                options: sortOptionsOverride,
                showRecommendedSort,
                showCustomSort,
                showTrackNumber,
                showAddedToPlaylist,
              }).map((option) => (
                <DropdownMenuItem
                  key={option.value}
                  onClick={() => handleSort(option.value)}
                  className="flex items-center justify-between"
                >
                  <span>{option.label}</span>
                  {sortConfig.field === option.value &&
                    (option.value === "custom" ? (
                      <Check className="w-4 h-4 text-primary" />
                    ) : (
                      <SortIcon className="w-4 h-4 text-primary" />
                    ))}
                </DropdownMenuItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        )}

        {/* Column visibility dropdown - only in list view */}
        {showColumns && viewMode === "list" && (
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <Button
                variant="ghost"
                size="icon"
                className="h-8 w-8"
                aria-label="Toggle columns"
              >
                <Columns className="w-4 h-4" />
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-48">
              <DropdownMenuLabel>Visible Columns</DropdownMenuLabel>
              <DropdownMenuSeparator />
              {columnOptions.map((option) => (
                <DropdownMenuCheckboxItem
                  key={option.key}
                  checked={columnVisibility[option.key]}
                  onCheckedChange={() => toggleColumn(option.key)}
                >
                  {option.label}
                </DropdownMenuCheckboxItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        )}

        {/* View mode toggle */}
        {showViewMode && (
          <>
            <Button
              variant={viewMode === "grid" ? "secondary" : "ghost"}
              size="icon"
              className="h-8 w-8"
              onClick={() => {
                hapticTap();
                onViewModeChange("grid");
              }}
              aria-label="Grid view"
              aria-pressed={viewMode === "grid"}
            >
              <Grid className="w-4 h-4" />
            </Button>
            <Button
              variant={viewMode === "list" ? "secondary" : "ghost"}
              size="icon"
              className="h-8 w-8"
              onClick={() => {
                hapticTap();
                onViewModeChange("list");
              }}
              aria-label="List view"
              aria-pressed={viewMode === "list"}
            >
              <List className="w-4 h-4" />
            </Button>
          </>
        )}

        {/* Advanced filters */}
        {showAdvancedFilters && <AdvancedFilterDialog />}

        {/* Active sort chip - shows current sort when non-default */}
        {showSort &&
          sortConfig.field !== "recommended" &&
          sortConfig.field !== "name" && (
            <div className="flex items-center animate-in fade-in-0 zoom-in-95 duration-200">
              <button
                type="button"
                onClick={() => {
                  hapticSelection();
                  onSortChange({ field: "name", direction: "asc" });
                }}
                className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-primary/10 text-primary text-xs font-medium hover:bg-primary/20 transition-colors"
                aria-label={`Sorted by ${sortOptions.find((o) => o.value === sortConfig.field)?.label ?? sortConfig.field}. Click to reset.`}
              >
                <SortIcon className="w-3 h-3" />
                {sortOptions.find((o) => o.value === sortConfig.field)?.label ??
                  sortConfig.field}
                <X className="w-3 h-3 ml-0.5 opacity-60" />
              </button>
            </div>
          )}
      </div>

      {/* Active filter badges */}
      {showAdvancedFilters && <ActiveFilterBadges />}
    </div>
  );
}

/**
 * Mobile overflow menu for song lists (e.g., playlist details, album details).
 * Contains shuffle, more actions (edit, add, delete), sort, column visibility, and view mode.
 */
interface SongListMobileMenuProps {
  // Shuffle
  onShuffle?: () => void;
  disableShuffle?: boolean;

  // More menu actions (edit playlist, add song, resolve missing, delete)
  onEditPlaylist?: () => void;
  onAddSong?: () => void;
  onResolveMissing?: () => void;
  showResolveMissing?: boolean;
  onDeletePlaylist?: () => void;

  // Sort
  sortConfig: SortConfig;
  onSortChange: (config: SortConfig) => void;
  showCustomSort?: boolean;
  showTrackNumber?: boolean;
  showAddedToPlaylist?: boolean;

  // View mode
  viewMode: ViewMode;
  onViewModeChange: (mode: ViewMode) => void;

  // Column visibility (optional, only for list view)
  columnVisibility?: ColumnVisibility;
  onColumnVisibilityChange?: (visibility: ColumnVisibility) => void;
}

export function SongListMobileMenu({
  onShuffle,
  disableShuffle = false,
  onEditPlaylist,
  onAddSong,
  onResolveMissing,
  showResolveMissing = false,
  onDeletePlaylist,
  sortConfig,
  onSortChange,
  showCustomSort = false,
  showTrackNumber = false,
  showAddedToPlaylist = false,
  viewMode,
  onViewModeChange,
  columnVisibility,
  onColumnVisibilityChange,
}: SongListMobileMenuProps) {
  const [open, setOpen] = useState(false);

  const handleSort = (field: SortField) => {
    if (field === "custom") {
      onSortChange({ field, direction: "asc" });
      return;
    }

    if (sortConfig.field === field) {
      onSortChange({
        field,
        direction: sortConfig.direction === "asc" ? "desc" : "asc",
      });
    } else {
      onSortChange({ field, direction: "asc" });
    }
  };

  const handleColumnToggle = (key: keyof ColumnVisibility) => {
    if (!columnVisibility || !onColumnVisibilityChange) return;
    onColumnVisibilityChange({
      ...columnVisibility,
      [key]: !columnVisibility[key],
    });
  };

  const SortIcon = sortConfig.direction === "asc" ? ArrowUp : ArrowDown;

  const hasMoreActions =
    onEditPlaylist ||
    onAddSong ||
    (showResolveMissing && onResolveMissing) ||
    onDeletePlaylist;

  return (
    <>
      <Button
        variant="ghost"
        size="icon"
        className="h-8 w-8"
        aria-label="More options"
        onClick={() => setOpen(true)}
      >
        <MoreHorizontal className="w-4 h-4" />
      </Button>
      <DrawerMenu open={open} onOpenChange={setOpen} title="Options">
        {/* Shuffle */}
        {onShuffle && (
          <>
            <DrawerMenuItem onClick={onShuffle} disabled={disableShuffle}>
              <Shuffle className="w-4 h-4" />
              Shuffle
            </DrawerMenuItem>
            <DrawerMenuSeparator />
          </>
        )}

        {/* Playlist actions */}
        {onEditPlaylist && (
          <DrawerMenuItem onClick={onEditPlaylist}>
            <Pencil className="w-4 h-4" />
            Edit Playlist
          </DrawerMenuItem>
        )}
        {onAddSong && (
          <DrawerMenuItem onClick={onAddSong}>
            <Plus className="w-4 h-4" />
            Add Song
          </DrawerMenuItem>
        )}
        {showResolveMissing && onResolveMissing && (
          <DrawerMenuItem onClick={onResolveMissing}>
            <RefreshCw className="w-4 h-4" />
            Resolve Missing
          </DrawerMenuItem>
        )}
        {onDeletePlaylist && (
          <DrawerMenuItem
            onClick={onDeletePlaylist}
            className="text-destructive"
          >
            <Trash2 className="w-4 h-4" />
            Delete Playlist
          </DrawerMenuItem>
        )}
        {hasMoreActions && <DrawerMenuSeparator />}

        {/* Sort collapsible */}
        <DrawerMenuCollapsible>
          <DrawerMenuCollapsibleTrigger>
            <ArrowUpDown className="w-4 h-4" />
            Sort
          </DrawerMenuCollapsibleTrigger>
          <DrawerMenuCollapsibleContent>
            {getVisibleSortOptions({
              showCustomSort,
              showTrackNumber,
              showAddedToPlaylist,
            }).map((option) => (
              <DrawerMenuItem
                key={option.value}
                onClick={() => handleSort(option.value)}
              >
                <span className="flex-1">{option.label}</span>
                {sortConfig.field === option.value &&
                  (option.value === "custom" ? (
                    <Check className="w-4 h-4 text-primary" />
                  ) : (
                    <SortIcon className="w-4 h-4 text-primary" />
                  ))}
              </DrawerMenuItem>
            ))}
          </DrawerMenuCollapsibleContent>
        </DrawerMenuCollapsible>

        {/* Column visibility collapsible - only in list view */}
        {viewMode === "list" &&
          columnVisibility &&
          onColumnVisibilityChange && (
            <DrawerMenuCollapsible>
              <DrawerMenuCollapsibleTrigger>
                <Columns className="w-4 h-4" />
                Columns
              </DrawerMenuCollapsibleTrigger>
              <DrawerMenuCollapsibleContent>
                {columnOptions.map((option) => (
                  <DrawerMenuCheckboxItem
                    key={option.key}
                    checked={columnVisibility[option.key]}
                    onCheckedChange={() => handleColumnToggle(option.key)}
                  >
                    {option.label}
                  </DrawerMenuCheckboxItem>
                ))}
              </DrawerMenuCollapsibleContent>
            </DrawerMenuCollapsible>
          )}

        {/* View mode */}
        <DrawerMenuSeparator />
        <DrawerMenuLabel>View</DrawerMenuLabel>
        <DrawerMenuItem onClick={() => onViewModeChange("grid")}>
          <Grid className="w-4 h-4" />
          Grid
          {viewMode === "grid" && (
            <Check className="w-4 h-4 ml-auto text-primary" />
          )}
        </DrawerMenuItem>
        <DrawerMenuItem onClick={() => onViewModeChange("list")}>
          <List className="w-4 h-4" />
          List
          {viewMode === "list" && (
            <Check className="w-4 h-4 ml-auto text-primary" />
          )}
        </DrawerMenuItem>
      </DrawerMenu>
    </>
  );
}

/**
 * Mobile filter input - a compact filter input for mobile views.
 */
interface MobileFilterInputProps {
  filter: string;
  onFilterChange: (filter: string) => void;
  placeholder?: string;
}

export function MobileFilterInput({
  filter,
  onFilterChange,
  placeholder = "Filter...",
}: MobileFilterInputProps) {
  return (
    <div className="relative w-full">
      <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
      <Input
        type="text"
        placeholder={placeholder}
        value={filter}
        onChange={(e) => onFilterChange(e.target.value)}
        className="pl-9 pr-8 h-9 bg-secondary border-0 rounded-full w-full"
        aria-label="Filter items"
      />
      {filter && (
        <Button
          variant="ghost"
          size="icon"
          className="absolute right-1 top-1/2 -translate-y-1/2 h-7 w-7"
          onClick={() => onFilterChange("")}
          aria-label="Clear filter"
        >
          <X className="w-3 h-3" />
        </Button>
      )}
    </div>
  );
}

/**
 * Mobile overflow menu for album/artist detail views.
 * Contains sort, column visibility, and view mode options.
 * Simpler than SongListMobileMenu - no playlist-specific actions.
 */
interface AlbumDetailMobileMenuProps {
  // Sort
  sortConfig: SortConfig;
  onSortChange: (config: SortConfig) => void;
  /** Show "Track Number" sort option (for album views) */
  showTrackNumber?: boolean;

  // View mode
  viewMode: ViewMode;
  onViewModeChange: (mode: ViewMode) => void;

  // Column visibility (optional, only for list view)
  columnVisibility?: ColumnVisibility;
  onColumnVisibilityChange?: (visibility: ColumnVisibility) => void;
}

export function AlbumDetailMobileMenu({
  sortConfig,
  onSortChange,
  showTrackNumber = false,
  viewMode,
  onViewModeChange,
  columnVisibility,
  onColumnVisibilityChange,
}: AlbumDetailMobileMenuProps) {
  const [open, setOpen] = useState(false);

  const handleSort = (field: SortField) => {
    // For "custom" sort (playlist order), don't toggle direction
    if (field === "custom") {
      onSortChange({ field, direction: "asc" });
      return;
    }
    if (sortConfig.field === field) {
      onSortChange({
        field,
        direction: sortConfig.direction === "asc" ? "desc" : "asc",
      });
    } else {
      onSortChange({ field, direction: "asc" });
    }
  };

  const handleColumnToggle = (key: keyof ColumnVisibility) => {
    if (!columnVisibility || !onColumnVisibilityChange) return;
    onColumnVisibilityChange({
      ...columnVisibility,
      [key]: !columnVisibility[key],
    });
  };

  const SortIcon = sortConfig.direction === "asc" ? ArrowUp : ArrowDown;

  return (
    <>
      <Button
        variant="ghost"
        size="icon"
        className="h-8 w-8"
        aria-label="Sort and view options"
        onClick={() => setOpen(true)}
      >
        <SlidersHorizontal className="w-4 h-4" />
      </Button>
      <DrawerMenu open={open} onOpenChange={setOpen} title="Sort & View">
        {/* Sort collapsible */}
        <DrawerMenuCollapsible>
          <DrawerMenuCollapsibleTrigger>
            <ArrowUpDown className="w-4 h-4" />
            Sort
          </DrawerMenuCollapsibleTrigger>
          <DrawerMenuCollapsibleContent>
            {getVisibleSortOptions({ showTrackNumber }).map((option) => (
              <DrawerMenuItem
                key={option.value}
                onClick={() => handleSort(option.value)}
              >
                <span className="flex-1">{option.label}</span>
                {sortConfig.field === option.value && (
                  <SortIcon className="w-4 h-4 text-primary" />
                )}
              </DrawerMenuItem>
            ))}
          </DrawerMenuCollapsibleContent>
        </DrawerMenuCollapsible>

        {/* Column visibility collapsible - only in list view */}
        {viewMode === "list" &&
          columnVisibility &&
          onColumnVisibilityChange && (
            <DrawerMenuCollapsible>
              <DrawerMenuCollapsibleTrigger>
                <Columns className="w-4 h-4" />
                Columns
              </DrawerMenuCollapsibleTrigger>
              <DrawerMenuCollapsibleContent>
                {columnOptions.map((option) => (
                  <DrawerMenuCheckboxItem
                    key={option.key}
                    checked={columnVisibility[option.key]}
                    onCheckedChange={() => handleColumnToggle(option.key)}
                  >
                    {option.label}
                  </DrawerMenuCheckboxItem>
                ))}
              </DrawerMenuCollapsibleContent>
            </DrawerMenuCollapsible>
          )}

        {/* View mode */}
        <DrawerMenuSeparator />
        <DrawerMenuLabel>View</DrawerMenuLabel>
        <DrawerMenuItem onClick={() => onViewModeChange("grid")}>
          <Grid className="w-4 h-4" />
          Grid
          {viewMode === "grid" && (
            <Check className="w-4 h-4 ml-auto text-primary" />
          )}
        </DrawerMenuItem>
        <DrawerMenuItem onClick={() => onViewModeChange("list")}>
          <List className="w-4 h-4" />
          List
          {viewMode === "list" && (
            <Check className="w-4 h-4 ml-auto text-primary" />
          )}
        </DrawerMenuItem>
      </DrawerMenu>
    </>
  );
}

// ===================================
// Drawer-compatible sort/view/column items for mobile merged menus
// ===================================

interface AlbumDetailDrawerMenuItemsProps {
  sortConfig: SortConfig;
  onSortChange: (config: SortConfig) => void;
  showTrackNumber?: boolean;
  viewMode: ViewMode;
  onViewModeChange: (mode: ViewMode) => void;
  columnVisibility?: ColumnVisibility;
  onColumnVisibilityChange?: (visibility: ColumnVisibility) => void;
  showCustomSort?: boolean;
  showAddedToPlaylist?: boolean;
}

export function AlbumDetailDrawerMenuItems({
  sortConfig,
  onSortChange,
  showTrackNumber = false,
  viewMode,
  onViewModeChange,
  columnVisibility,
  onColumnVisibilityChange,
  showCustomSort = false,
  showAddedToPlaylist = false,
}: AlbumDetailDrawerMenuItemsProps) {
  const handleSort = (field: SortField) => {
    if (field === "custom") {
      onSortChange({ field, direction: "asc" });
      return;
    }
    if (sortConfig.field === field) {
      onSortChange({
        field,
        direction: sortConfig.direction === "asc" ? "desc" : "asc",
      });
    } else {
      onSortChange({ field, direction: "asc" });
    }
  };

  const handleColumnToggle = (key: keyof ColumnVisibility) => {
    if (!columnVisibility || !onColumnVisibilityChange) return;
    onColumnVisibilityChange({
      ...columnVisibility,
      [key]: !columnVisibility[key],
    });
  };

  const SortIcon = sortConfig.direction === "asc" ? ArrowUp : ArrowDown;

  return (
    <>
      <DrawerMenuSeparator />
      <DrawerMenuCollapsible>
        <DrawerMenuCollapsibleTrigger>
          <ArrowUpDown className="w-4 h-4 mr-2" />
          Sort
        </DrawerMenuCollapsibleTrigger>
        <DrawerMenuCollapsibleContent>
          {getVisibleSortOptions({
            showCustomSort,
            showTrackNumber,
            showAddedToPlaylist,
          }).map((option) => (
            <DrawerMenuItem
              key={option.value}
              onClick={() => handleSort(option.value)}
            >
              <span>{option.label}</span>
              {sortConfig.field === option.value && (
                <SortIcon className="w-4 h-4 ml-auto text-primary!" />
              )}
            </DrawerMenuItem>
          ))}
        </DrawerMenuCollapsibleContent>
      </DrawerMenuCollapsible>

      {viewMode === "list" && columnVisibility && onColumnVisibilityChange && (
        <DrawerMenuCollapsible>
          <DrawerMenuCollapsibleTrigger>
            <Columns className="w-4 h-4 mr-2" />
            Columns
          </DrawerMenuCollapsibleTrigger>
          <DrawerMenuCollapsibleContent>
            {columnOptions.map((option) => (
              <DrawerMenuItem
                key={option.key}
                onClick={() => handleColumnToggle(option.key)}
              >
                <span>{option.label}</span>
                {columnVisibility[option.key] && (
                  <Check className="w-4 h-4 ml-auto text-primary!" />
                )}
              </DrawerMenuItem>
            ))}
          </DrawerMenuCollapsibleContent>
        </DrawerMenuCollapsible>
      )}

      <DrawerMenuSeparator />
      <DrawerMenuItem onClick={() => onViewModeChange("grid")}>
        <Grid className="w-4 h-4 mr-2" />
        Grid
        {viewMode === "grid" && (
          <Check className="w-4 h-4 ml-auto text-primary!" />
        )}
      </DrawerMenuItem>
      <DrawerMenuItem onClick={() => onViewModeChange("list")}>
        <List className="w-4 h-4 mr-2" />
        List
        {viewMode === "list" && (
          <Check className="w-4 h-4 ml-auto text-primary!" />
        )}
      </DrawerMenuItem>
    </>
  );
}
