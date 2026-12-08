import { Api } from './api';

export interface VoiceOpened { id: string; grantedSeconds: number; sessionLeftSeconds: number | null; limitedBy: string | null }
interface VoiceBeat { usedSeconds: number; leftSeconds: number; stop: boolean; reason: string | null }

/**
 * The minutes of voice of one call (ai.voice_sessions): opened before the microphone test, a beat every 10 s while the
 * call is on, closed at the end. The server counts the time on its own clock and stops at the plan's limit; this only
 * says it is still connected. A pause closes it (the time paused is not counted) and « Reprendre » opens another with
 * what is left: a reload or a reconnection never gives the time twice.
 */
export class VoiceMeter {
  private id: string | null = null;
  private timer: ReturnType<typeof setInterval> | null = null;
  private granted = 0;
  private used = 0;
  private from = 0;

  /** stop: the time is up (or the call was closed by the server), with the reason. */
  constructor(private readonly api: Api, private readonly session: () => string, private readonly mode: () => 'live' | 'own',
              private readonly stop: (reason: string) => void) {}

  get open(): boolean { return !!this.id; }

  /** Seconds left in this call, counted down between two beats. */
  left(): number {
    if (!this.id) return 0;
    const since = this.from ? Math.floor((performance.now() - this.from) / 1000) : 0;
    return Math.max(0, this.granted - this.used - Math.min(since, 10));
  }

  /** Opens a call; the error (limit reached) goes to the caller, with the server's message. */
  async start(): Promise<VoiceOpened> {
    if (this.id) await this.end('left');
    const o = await this.api.post<VoiceOpened>('/api/ai/voice/sessions', { session: this.session(), mode: this.mode() });
    this.id = o.id;
    this.granted = o.grantedSeconds;
    this.used = 0;
    this.from = 0;
    await this.beat();
    this.timer = setInterval(() => void this.beat(), 10_000);
    return o;
  }

  private async beat(): Promise<void> {
    const id = this.id;
    if (!id) return;
    try {
      const b = await this.api.post<VoiceBeat>(`/api/ai/voice/sessions/${id}/beat`, {});
      if (id !== this.id) return;
      this.used = b.usedSeconds;
      this.from = performance.now();
      if (b.stop) {
        this.clear();
        this.stop(b.reason ?? 'limit');
      }
    } catch {
      // A beat lost on the way: the next one counts the gap (up to 20 s).
    }
  }

  /** The call ends or pauses. keepalive: also sent when the page closes. */
  async end(reason: 'done' | 'left' | 'error' = 'done'): Promise<void> {
    const id = this.id;
    this.clear();
    if (!id) return;
    await fetch(`/api/ai/voice/sessions/${id}/end`, {
      method: 'POST', credentials: 'include', keepalive: true,
      headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(/(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1] ?? '') }, body: JSON.stringify({ reason }),
    }).catch(() => undefined);
  }

  private clear(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.id = null;
  }
}

/** « 9 min », « 45 s ». */
export function voiceTime(seconds: number): string {
  return seconds >= 60 ? `${Math.floor(seconds / 60)} min` : `${Math.max(0, Math.round(seconds))} s`;
}
