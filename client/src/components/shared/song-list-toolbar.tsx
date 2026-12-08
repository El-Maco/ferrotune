import { useState } from "react";
import {
  Search,
  X,
  ArrowUpDown,
  ArrowUp,
  ArrowDown,
  Columns,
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
} from "@/components/shared/drawer-menu";
import { hapticSelection, hapticTap, hapticToggle } from "@/lib/utils/haptic";
import {
  nextSortConfig,
  sortHasDirection,
  sortLabel,
  type SortOption,
} from "@/lib/sorting";
import type { ColumnVisibility, SortConfig, SortField } from "@/lib/store/ui";

export type { SortConfig } from "@/lib/store/ui";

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

/** The menu's marker for the active sort: a check for orders without direction. */
function ActiveSortIcon({
  sortConfig,
  className,
}: {
  sortConfig: SortConfig;
  className: string;
}) {
  if (!sortHasDirection(sortConfig.field)) {
    return <Check className={className} />;
  }
  const Icon = sortConfig.direction === "asc" ? ArrowUp : ArrowDown;
  return <Icon className={className} />;
}

function toggledColumns(
  columnVisibility: ColumnVisibility,
  key: keyof ColumnVisibility,
): ColumnVisibility {
  return { ...columnVisibility, [key]: !columnVisibility[key] };
}

interface SongListToolbarProps {
  // Filter
  filter: string;
  onFilterChange: (filter: string) => void;
  filterPlaceholder?: string;

  // Sort: the view's menu and the order it starts in (the reset target of the
  // active sort chip)
  sortConfig: SortConfig;
  onSortChange: (config: SortConfig) => void;
  sortOptions: readonly SortOption[];
  defaultSort: SortConfig;

  // Columns
  columnVisibility?: ColumnVisibility;
  onColumnVisibilityChange?: (visibility: ColumnVisibility) => void;

  // Optional: hide certain controls
  showFilter?: boolean;
  showSort?: boolean;
  showAdvancedFilters?: boolean;
}

export function SongListToolbar({
  filter,
  onFilterChange,
  filterPlaceholder = "Filter...",
  sortConfig,
  onSortChange,
  sortOptions,
  defaultSort,
  columnVisibility,
  onColumnVisibilityChange,
  showFilter = true,
  showSort = true,
  showAdvancedFilters = false,
}: SongListToolbarProps) {
  const handleSort = (field: SortField) => {
    hapticSelection();
    onSortChange(nextSortConfig(sortConfig, field));
  };

  const isDefaultSort =
    sortConfig.field === defaultSort.field &&
    (!sortHasDirection(sortConfig.field) ||
      sortConfig.direction === defaultSort.direction);
  const activeLabel = sortLabel(sortOptions, sortConfig.field);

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
        {showSort && sortOptions.length > 1 && (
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
            <DropdownMenuContent align="end" className="w-56">
              <DropdownMenuLabel>Sort by</DropdownMenuLabel>
              <DropdownMenuSeparator />
              {sortOptions.map((option) => (
                <DropdownMenuItem
                  key={option.value}
                  onClick={() => handleSort(option.value)}
                  className="flex items-center justify-between"
                >
                  <span>{option.label}</span>
                  {sortConfig.field === option.value && (
                    <ActiveSortIcon
                      sortConfig={sortConfig}
                      className="w-4 h-4 text-primary"
                    />
                  )}
                </DropdownMenuItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        )}

        {/* Column visibility dropdown */}
        {columnVisibility && onColumnVisibilityChange && (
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
                  onCheckedChange={() => {
                    hapticToggle();
                    onColumnVisibilityChange(
                      toggledColumns(columnVisibility, option.key),
                    );
                  }}
                >
                  {option.label}
                </DropdownMenuCheckboxItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        )}

        {/* Advanced filters */}
        {showAdvancedFilters && <AdvancedFilterDialog />}

        {/* Active sort chip: shows a sort other than the view's own order */}
        {showSort && !isDefaultSort && (
          <div className="flex items-center animate-in fade-in-0 zoom-in-95 duration-200">
            <button
              type="button"
              onClick={() => {
                hapticSelection();
                onSortChange(defaultSort);
              }}
              className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-primary/10 text-primary text-xs font-medium hover:bg-primary/20 transition-colors"
              aria-label={`Sorted by ${activeLabel}. Click to reset.`}
            >
              {sortHasDirection(sortConfig.field) &&
                (sortConfig.direction === "asc" ? (
                  <ArrowUp className="w-3 h-3" />
                ) : (
                  <ArrowDown className="w-3 h-3" />
                ))}
              {activeLabel}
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

/** Drawer sections for sorting a song list and choosing its columns. */
interface SongListDrawerSectionsProps {
  sortConfig: SortConfig;
  onSortChange: (config: SortConfig) => void;
  sortOptions: readonly SortOption[];
  columnVisibility?: ColumnVisibility;
  onColumnVisibilityChange?: (visibility: ColumnVisibility) => void;
}

export function SongListDrawerMenuItems({
  sortConfig,
  onSortChange,
  sortOptions,
  columnVisibility,
  onColumnVisibilityChange,
}: SongListDrawerSectionsProps) {
  return (
    <>
      {sortOptions.length > 1 && (
        <DrawerMenuCollapsible>
          <DrawerMenuCollapsibleTrigger>
            <ArrowUpDown className="w-4 h-4" />
            Sort
          </DrawerMenuCollapsibleTrigger>
          <DrawerMenuCollapsibleContent>
            {sortOptions.map((option) => (
              <DrawerMenuItem
                key={option.value}
                onClick={() =>
                  onSortChange(nextSortConfig(sortConfig, option.value))
                }
              >
                <span className="flex-1">{option.label}</span>
                {sortConfig.field === option.value && (
                  <ActiveSortIcon
                    sortConfig={sortConfig}
                    className="w-4 h-4 ml-auto text-primary"
                  />
                )}
              </DrawerMenuItem>
            ))}
          </DrawerMenuCollapsibleContent>
        </DrawerMenuCollapsible>
      )}

      {columnVisibility && onColumnVisibilityChange && (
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
                onCheckedChange={() =>
                  onColumnVisibilityChange(
                    toggledColumns(columnVisibility, option.key),
                  )
                }
              >
                {option.label}
              </DrawerMenuCheckboxItem>
            ))}
          </DrawerMenuCollapsibleContent>
        </DrawerMenuCollapsible>
      )}
    </>
  );
}

/**
 * Mobile overflow menu for playlist-style song lists: shuffle, playlist
 * actions (edit, add, delete), sort and columns.
 */
interface SongListMobileMenuProps extends SongListDrawerSectionsProps {
  // Shuffle
  onShuffle?: () => void;
  disableShuffle?: boolean;

  // More menu actions (edit playlist, add song, resolve missing, delete)
  onEditPlaylist?: () => void;
  onAddSong?: () => void;
  onResolveMissing?: () => void;
  showResolveMissing?: boolean;
  onDeletePlaylist?: () => void;
}

export function SongListMobileMenu({
  onShuffle,
  disableShuffle = false,
  onEditPlaylist,
  onAddSong,
  onResolveMissing,
  showResolveMissing = false,
  onDeletePlaylist,
  ...sections
}: SongListMobileMenuProps) {
  const [open, setOpen] = useState(false);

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

        <SongListDrawerMenuItems {...sections} />
      </DrawerMenu>
    </>
  );
}

/** Mobile sort and columns menu for song lists without other actions. */
export function SongListOptionsMenu(props: SongListDrawerSectionsProps) {
  const [open, setOpen] = useState(false);

  return (
    <>
      <Button
        variant="ghost"
        size="icon"
        className="h-8 w-8"
        aria-label="Sort and column options"
        onClick={() => setOpen(true)}
      >
        <SlidersHorizontal className="w-4 h-4" />
      </Button>
      <DrawerMenu open={open} onOpenChange={setOpen} title="Sort & Columns">
        <SongListDrawerMenuItems {...props} />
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
