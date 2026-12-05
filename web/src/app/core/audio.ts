import { Router, NavigationStart } from '@angular/router';

/**
 * The one place that owns every sound and every microphone of the page: the AI's voice (server audio
 * or the browser's voice), the microphone streams, the recorders, the level meters and the requests
 * on the way (voice, transcription). {@link stopAllAudio} stops all of them at once; it runs when the
 * route changes, when the tab is closed or hidden for good (pagehide), and when a voice page is left.
 * A sound whose request was sent before a stop never plays after it: each start reads the
 * {@link audioEpoch} and gives up when it changed.
 */

type Stoppable = { stop: () => void };

const live = new Set<Stoppable>();
let epoch = 0;
let guarded = false;

/** Changes on every stop: a sound or a recording started before it must not go on. */
export function audioEpoch(): number {
  return epoch;
}

/** Registers something to stop with the rest; returns the function that forgets it (once it ended by itself). */
export function holdAudio(item: Stoppable): () => void {
  live.add(item);
  return () => live.delete(item);
}

/** A microphone stream: its tracks are released on stop (the browser's « micro en cours » goes away). */
export function holdStream(stream: MediaStream): () => void {
  return holdAudio({ stop: () => stream.getTracks().forEach((t) => t.stop()) });
}

/** A recorder: stopped without sending what it recorded. */
export function holdRecorder(recorder: MediaRecorder): () => void {
  return holdAudio({
    stop: () => {
      if (recorder.state !== 'inactive') {
        recorder.ondataavailable = null;
        recorder.onstop = null;
        recorder.stop();
      }
    },
  });
}

/** A request on the way (voice, transcription): aborted on stop. */
export function holdRequest(): AbortController {
  const controller = new AbortController();
  const forget = holdAudio({ stop: () => controller.abort() });
  controller.signal.addEventListener('abort', forget, { once: true });
  return controller;
}

/** Stops every sound, every microphone, every recorder and every request of the voice pages. */
export function stopAllAudio(): void {
  epoch++;
  for (const item of [...live]) {
    try {
      item.stop();
    } catch {
      // Already stopped.
    }
  }
  live.clear();
  if (typeof window !== 'undefined' && 'speechSynthesis' in window) speechSynthesis.cancel();
}

/**
 * Installs, once for the whole app, the stop on route change and on tab close. Call it from the
 * constructor of any component that speaks or listens (it needs the router of the app).
 */
export function guardAudio(router: Router): void {
  if (guarded) return;
  guarded = true;
  router.events.subscribe((e) => {
    if (e instanceof NavigationStart) {
      // Moving between questions of the same session (?q=) is not leaving the page.
      const from = router.url.split('?')[0];
      const to = e.url.split('?')[0];
      if (from !== to) stopAllAudio();
    }
  });
  window.addEventListener('pagehide', stopAllAudio);
}
