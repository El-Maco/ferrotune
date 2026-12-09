import { atom } from "jotai";

export interface LidarrRemovalTarget {
  entityType: "artist" | "album" | "song";
  entityId: string;
  entityName: string;
}

/**
 * App-level target for the Lidarr removal dialog. Menus only set this atom;
 * the dialog lives at the shell level so it survives the menu closing.
 */
export const lidarrRemovalTargetAtom = atom<LidarrRemovalTarget | null>(null);
