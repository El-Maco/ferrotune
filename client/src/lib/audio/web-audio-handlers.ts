/**
 * Factory for web audio event handlers (HTMLAudioElement events).
 *
 * Extracted from hooks.ts — creates the event handler functions attached
 * to both audio elements. Follows the same factory pattern as
 * `createNetworkErrorHandlers()`.
 */

import {
  checkAndScrobble,
  startListening,
  startListeningUpdateInterval,
  trackListening,
  pauseListening,
  logListeningTimeAndReset,
} from "@/lib/audio/listening";
import {
  startClippingDetection,
  stopClippingDetection,
} from "@/lib/audio/clipping-detector";
import {
  performGaplessHandoff,
  checkAndStartPreBuffering,
  resetPreBufferRetry,
} from "@/lib/audio/gapless-playback";
import {
  audioElements,
  activeIndex,
  analyserNode,
  preBufferedTrackId,
  resumeAudioContext,
  invalidatePreBuffer,
  setPreBufferReady,
} from "@/lib/audio/web-audio";
import {
  getCurrentStreamTimeOffset,
  setCurrentStreamTimeOffset,
} from "./seeking-control";
import { getPlaybackDuration } from "./duration";
import { createNetworkErrorHandlers } from "./network-error-recovery";
import {
  isEndingQueue,
  setIsEndingQueue,
  isLoadingNewTrack,
  setIsLoadingNewTrack,
  isIntentionalStop,
  setIsGaplessHandoff,
  setGaplessHandoffExpectedTrackId,
  currentLoadedTrackId,
  setCurrentLoadedTrackId,
} from "@/lib/audio/engine-state";
import type { EngineStateSnapshot, EngineSetters } from "./engine-types";
import { selfTakeoverPending } from "@/lib/store/session";

/**
 * Whether another client (a phone, a Chromecast, another tab) owns the
 * session's audio, so this tab must stay silent. A tab claiming playback
 * marks `selfTakeoverPending` before it plays, while its owner state may not
 * have caught up yet.
 */
export function anotherClientOwnsAudio(
  state: Pick<EngineStateSnapshot, "ownerClientId" | "clientId">,
  claimingPlayback: boolean,
): boolean {
  return (
    !claimingPlayback &&
    state.ownerClientId !== null &&
    state.clientId !== "" &&
    state.ownerClientId !== state.clientId
  );
}

export interface WebAudioHandlerDeps {
  stateRef: React.RefObject<EngineStateSnapshot>;
  settersRef: React.RefObject<EngineSetters>;
  lastStreamUrlRef: React.RefObject<string | null>;
}

export interface WebAudioHandlers {
  /** All [eventName, handler] pairs to attach to both audio elements. */
  events: Array<[string, (e: Event) => void]>;
  /** Clear the stall recovery timer (exposed for cleanup). */
  clearStallTimer: () => void;
}

export function createWebAudioHandlers({
  stateRef,
  settersRef,
  lastStreamUrlRef,
}: WebAudioHandlerDeps): WebAudioHandlers {
  /** Returns true if the event came from the currently active element */
  const isFromActive = (e: Event): boolean => {
    return e.target === audioElements[activeIndex];
  };

  /** Position in the song (not the stream) of the event's element. */
  const positionOf = (e: Event) =>
    (e.target as HTMLAudioElement).currentTime + getCurrentStreamTimeOffset();

  const handlePlay = (e: Event) => {
    if (!isFromActive(e)) return;
    if (anotherClientOwnsAudio(stateRef.current, selfTakeoverPending.value)) {
      // A background tab restoring or auto-advancing must never play over
      // the session's owner (e.g. while casting).
      console.debug(
        "[Audio] Not playing: another client owns the session",
        stateRef.current.ownerClientId,
      );
      (e.target as HTMLAudioElement).pause();
      return;
    }
    console.debug("[Audio] play event fired on active element", activeIndex);
    settersRef.current.setPlaybackState("playing");

    // Start real-time clipping detection
    if (analyserNode && stateRef.current.clippingDetectionEnabled) {
      startClippingDetection(
        analyserNode,
        settersRef.current.setClippingState,
        () => audioElements[activeIndex]?.volume ?? 1,
      );
    }

    // Track listening time for the track this element holds: after a gapless
    // handoff `currentSong` can still be the previous one.
    const songId = currentLoadedTrackId ?? stateRef.current.currentSong?.id;
    if (songId) {
      startListening(songId, positionOf(e));
      startListeningUpdateInterval();
    }
  };

  const handlePause = (e: Event) => {
    if (!isFromActive(e)) return;
    console.debug("[Audio] pause event fired on active element", activeIndex);
    pauseListening(positionOf(e));
    // Don't overwrite "ended" state - that's intentional when queue finishes
    if (isEndingQueue) {
      setIsEndingQueue(false);
      return;
    }
    settersRef.current.setPlaybackState("paused");

    // Stop clipping detection while paused
    stopClippingDetection();
  };

  const handleEnded = (e: Event) => {
    if (!isFromActive(e)) return;
    console.debug("[Audio] ended event fired on active element", activeIndex);
    // Stop clipping detection
    stopClippingDetection();
    // Log listening time before moving to next track
    logListeningTimeAndReset();

    if (anotherClientOwnsAudio(stateRef.current, selfTakeoverPending.value)) {
      // Advancing would take the session over from its owner.
      console.debug("[Audio] Not advancing: another client owns the session");
      settersRef.current.setPlaybackState("paused");
      return;
    }

    // Handle repeat-one mode: just restart the track
    const state = stateRef.current;
    const currentActive = audioElements[activeIndex]!;
    if (state.queueState?.repeatMode === "one") {
      currentActive.currentTime = 0;
      resumeAudioContext().then(() => {
        currentActive.play().catch(console.error);
      });
      return;
    }

    // Check if we're at the end of the queue with no repeat
    if (state.queueState) {
      const isLastTrack =
        state.queueState.currentIndex >= state.queueState.totalCount - 1;
      if (isLastTrack && state.queueState.repeatMode !== "all") {
        // End of queue - mark as ended
        setIsEndingQueue(true);
        settersRef.current.setCurrentTime(0);
        settersRef.current.setPlaybackState("ended");
        invalidatePreBuffer();
        return;
      }
    }

    // =====================================================================
    // GAPLESS HANDOFF: if pre-buffer is ready, swap immediately
    // =====================================================================
    if (
      performGaplessHandoff(
        stateRef.current,
        {
          setAudioElement: settersRef.current.setAudioElement,
          setHasScrobbled: settersRef.current.setHasScrobbled,
          setCurrentTime: settersRef.current.setCurrentTime,
          setBuffered: settersRef.current.setBuffered,
          setDuration: settersRef.current.setDuration,
          goToNext: settersRef.current.goToNext,
        },
        lastStreamUrlRef,
        {
          setCurrentLoadedTrackId: (id) => {
            setCurrentLoadedTrackId(id);
          },
          setIsGaplessHandoff: (v) => {
            setIsGaplessHandoff(v);
          },
          setGaplessHandoffExpectedTrackId: (id) => {
            setGaplessHandoffExpectedTrackId(id);
          },
        },
      )
    ) {
      return;
    }

    // No pre-buffer ready, fall back to standard next track
    settersRef.current.goToNext();
  };

  const handleTimeUpdate = (e: Event) => {
    if (!isFromActive(e)) return;
    const activeAudio = audioElements[activeIndex]!;
    // timeupdate proves playback is progressing — clear any stall timer
    clearStallTimer();
    // Add the stream time offset to get the real position in the song
    const realTime = activeAudio.currentTime + getCurrentStreamTimeOffset();
    settersRef.current.setCurrentTime(realTime);
    trackListening(realTime);

    // Also update buffered during timeupdate as a fallback
    if (activeAudio.buffered.length > 0) {
      const rawBuffered = activeAudio.buffered.end(
        activeAudio.buffered.length - 1,
      );
      settersRef.current.setBuffered(
        rawBuffered + getCurrentStreamTimeOffset(),
      );
    }

    const state = stateRef.current;
    const duration = getPlaybackDuration(
      state.currentSong,
      activeAudio.duration,
    );
    checkAndScrobble(
      state,
      duration,
      settersRef.current.setHasScrobbled,
      settersRef.current.invalidatePlayCountQueries,
    );

    // Pre-buffer logic: start loading next track when near the end
    checkAndStartPreBuffering(activeAudio, duration, state);
  };

  const handleDurationChange = (e: Event) => {
    if (!isFromActive(e)) return;
    const activeAudio = audioElements[activeIndex]!;
    const state = stateRef.current;
    settersRef.current.setDuration(
      getPlaybackDuration(state.currentSong, activeAudio.duration),
    );
  };

  const handleProgress = (e: Event) => {
    if (!isFromActive(e)) return;
    // progress proves buffering is advancing — clear any stall timer
    clearStallTimer();
    const activeAudio = audioElements[activeIndex]!;
    if (activeAudio.buffered.length > 0) {
      settersRef.current.setBuffered(
        activeAudio.buffered.end(activeAudio.buffered.length - 1) +
          getCurrentStreamTimeOffset(),
      );
    }
  };

  const handleLoadStart = (e: Event) => {
    if (!isFromActive(e)) return;
    console.debug("[Audio] loadstart event on active element");
    if (!stateRef.current.isRestoringQueue && !isIntentionalStop) {
      settersRef.current.setPlaybackState("loading");
    }
  };

  const handleCanPlay = (e: Event) => {
    const audioElement = e.target as HTMLAudioElement;

    // Check if this is from the pre-buffer (inactive) element
    if (!isFromActive(e)) {
      if (
        audioElement === audioElements[activeIndex === 0 ? 1 : 0] &&
        preBufferedTrackId
      ) {
        console.debug(
          "[Audio] Pre-buffer element is ready to play:",
          preBufferedTrackId,
        );
        setPreBufferReady(true);
        resetPreBufferRetry();
      }
      return;
    }

    console.debug("[Audio] canplay event on active element");
    clearStallTimer();
    const state = stateRef.current;

    if (
      !audioElement.src ||
      audioElement.src === "" ||
      audioElement.src === window.location.href
    ) {
      console.debug("[Audio] Skipping auto-play because src is empty");
      return;
    }

    // A paused restore suppresses auto-play so the restored session stays
    // paused — but it must never drop an explicit user play. A restore that
    // completes after the user pressed play (the boot restore can still be in
    // flight) would otherwise force the app back to "paused".
    if (state.isRestoringQueue && state.playbackState !== "playing") {
      console.debug(
        "[Audio] Skipping auto-play because queue is being restored",
      );
      setIsLoadingNewTrack(false);
      settersRef.current.setPlaybackState("paused");
      return;
    }

    if (state.playbackState === "paused" && !isLoadingNewTrack) {
      console.debug("[Audio] Skipping auto-play because playback is paused");
      return;
    }

    if (state.playbackState === "ended" && !isLoadingNewTrack) {
      console.debug("[Audio] Skipping auto-play because queue has ended");
      settersRef.current.setPlaybackState("ended");
      return;
    }
    setIsLoadingNewTrack(false);
    resumeAudioContext().then(() => {
      audioElement.play().catch((err) => {
        console.error("[Audio] Failed to play on canplay:", err);
      });
    });
  };

  // --- Stall/waiting recovery and network error retry ---
  // Delegates to network-error-recovery.ts for stall detection, error
  // classification, and automatic retry with exponential backoff.
  const errorRecovery = createNetworkErrorHandlers({
    stateRef,
    settersRef,
    isFromActive,
    getIsIntentionalStop: () => isIntentionalStop,
    setIsLoadingNewTrack: (v) => {
      setIsLoadingNewTrack(v);
    },
    getCurrentStreamTimeOffset,
    setCurrentStreamTimeOffset,
  });
  const { clearStallTimer } = errorRecovery;

  const events: Array<[string, (e: Event) => void]> = [
    ["play", handlePlay],
    ["pause", handlePause],
    ["ended", handleEnded],
    ["timeupdate", handleTimeUpdate],
    ["durationchange", handleDurationChange],
    ["progress", handleProgress],
    ["loadstart", handleLoadStart],
    ["canplay", handleCanPlay],
    ["waiting", errorRecovery.handleWaiting],
    ["stalled", errorRecovery.handleStalled],
    ["playing", errorRecovery.handlePlaying],
    ["error", errorRecovery.handleError],
  ];

  return { events, clearStallTimer };
}
