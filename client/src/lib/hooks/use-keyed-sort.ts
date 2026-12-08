import { useAtom, type WritableAtom } from "jotai";
import type { SortConfig } from "@/lib/store/ui";

type SortMapAtom = WritableAtom<
  Record<string, SortConfig>,
  [
    | Record<string, SortConfig>
    | ((prev: Record<string, SortConfig>) => Record<string, SortConfig>),
  ],
  void
>;

/**
 * One list's sort out of a map of sorts keyed by id (each playlist, smart
 * playlist and home section remembers its own). Choosing the fallback removes
 * the entry, so the map only holds lists that were re-sorted.
 */
export function useKeyedSort(
  mapAtom: SortMapAtom,
  id: string | null | undefined,
  fallback: SortConfig,
): [SortConfig, (config: SortConfig) => void] {
  const [sorts, setSorts] = useAtom(mapAtom);
  const sortConfig = (id ? sorts[id] : undefined) ?? fallback;

  const setSortConfig = (config: SortConfig) => {
    if (!id) return;
    setSorts((prev) => {
      const next = { ...prev };
      if (
        config.field === fallback.field &&
        config.direction === fallback.direction
      ) {
        delete next[id];
      } else {
        next[id] = config;
      }
      return next;
    });
  };

  return [sortConfig, setSortConfig];
}
