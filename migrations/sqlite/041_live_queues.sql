-- Lazy queues are now live: they read the source list (playlist, library,
-- search, genre, folder) on demand, follow the playing entry by its key when
-- the list shifts, and shuffle by a seeded hash of each entry, so nothing
-- about the list is stored.
DELETE FROM play_queue_up_next WHERE session_id IN (
    SELECT session_id FROM play_queues
    WHERE is_lazy = 1 AND (song_ids_json IS NOT NULL
        OR source_type NOT IN ('library', 'search', 'genre', 'directory', 'directoryFlat'))
);
DELETE FROM play_queues
WHERE is_lazy = 1 AND (song_ids_json IS NOT NULL
    OR source_type NOT IN ('library', 'search', 'genre', 'directory', 'directoryFlat'));
ALTER TABLE play_queues DROP COLUMN song_ids_json;
ALTER TABLE play_queues DROP COLUMN total_count;
-- The playing entry of a live queue: a playlist entry id or a song id.
ALTER TABLE play_queues ADD COLUMN current_entry_key TEXT;
-- The entry a live shuffle starts from; the rest follow in seeded hash order.
ALTER TABLE play_queues ADD COLUMN shuffle_anchor_key TEXT;
