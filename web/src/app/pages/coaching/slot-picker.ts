import { Component, computed, effect, inject, input, model, signal } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { fmtTime, tunisDay } from '../../core/format';

const WEEKDAY = new Intl.DateTimeFormat('fr-FR', { weekday: 'short', timeZone: 'Africa/Tunis' });
const DAY = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', timeZone: 'Africa/Tunis' });
const MONTH = new Intl.DateTimeFormat('fr-FR', { month: 'short', timeZone: 'Africa/Tunis' });

/** The free slots of a coach for one format: a day, then a time (Tunis time). */
@Component({
  selector: 'nr-slot-picker',
  styles: `
    .days{display:grid;grid-template-columns:repeat(3,1fr);gap:6px}
    .days button{display:flex;flex-direction:column;align-items:center;padding:8px 0;border:1px solid var(--border-default);border-radius:8px;background:#fff;font:500 11px/14px var(--font);color:var(--text-secondary);cursor:pointer}
    .days button b{font:600 15px/20px var(--font);color:#1f2a2e}
    .days button.on{border-color:#2f7053;background:#e6f0ea}
    .slots{display:grid;grid-template-columns:repeat(3,1fr);gap:6px}
    .slots button{height:34px;border:1px solid var(--border-default);border-radius:8px;background:#fff;font:600 13px/18px var(--font);color:#1f2a2e;cursor:pointer}
    .slots button.on{background:#2f7053;border-color:#2f7053;color:#fff}
  `,
  template: `
    <div class="field"><span class="lbl">Jour</span>
      @if (loading()) { <div class="loading"><span class="spin"></span>Créneaux…</div> }
      @else if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      @else if (!days().length) { <p class="b12 c-sec">Pas de créneau libre ces 14 jours.</p> }
      @else {
        <div class="days">
          @for (d of days().slice(0, 9); track d.key) {
            <button type="button" [class.on]="dayKey() === d.key" [attr.aria-pressed]="dayKey() === d.key"
                    (click)="dayKey.set(d.key); slot.set(null)">{{ d.weekday }}<b>{{ d.day }}</b>{{ d.month }}</button>
          }
        </div>
      }
    </div>
    @if (times().length) {
      <div class="field"><span class="lbl">Heure (Tunis)</span>
        <div class="slots">
          @for (t of times(); track t) {
            <button type="button" [class.on]="slot() === t" [attr.aria-pressed]="slot() === t" (click)="slot.set(t)">{{ time(t) }}</button>
          }
        </div>
      </div>
    }
  `,
  host: { style: 'display: flex; flex-direction: column; gap: 14px' },
})
export class SlotPicker {
  private readonly api = inject(Api);
  readonly coachId = input.required<string>();
  readonly formatId = input.required<string>();
  /** Bump it to read the slots again (after « slot_taken »). */
  readonly reload = input(0);
  readonly slot = model<string | null>(null);

  protected readonly list = signal<string[]>([]);
  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly dayKey = signal<string | null>(null);
  protected readonly time = fmtTime;
  protected readonly days = computed(() => {
    const seen = new Map<string, { key: string; weekday: string; day: string; month: string }>();
    for (const s of this.list()) {
      const key = tunisDay(s);
      if (!seen.has(key)) {
        const d = new Date(s);
        seen.set(key, { key, weekday: WEEKDAY.format(d), day: DAY.format(d), month: MONTH.format(d) });
      }
    }
    return [...seen.values()];
  });
  protected readonly times = computed(() => this.list().filter((s) => tunisDay(s) === this.dayKey()));

  constructor() {
    effect(() => {
      const coach = this.coachId();
      const format = this.formatId();
      this.reload();
      void this.load(coach, format);
    });
  }

  private async load(coach: string, format: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    this.slot.set(null);
    try {
      const slots = await this.api.get<string[]>(`/api/coach/coaches/${coach}/slots`, { formatId: format, days: 14 });
      this.list.set(slots);
      this.dayKey.set(slots.length ? tunisDay(slots[0]) : null);
    } catch (e) {
      this.list.set([]);
      this.error.set(messageOf(e));
    } finally {
      this.loading.set(false);
    }
  }
}
