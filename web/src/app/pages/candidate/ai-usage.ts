import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Api } from '../../core/api';

/**
 * GET /api/ai/usage/me: the share of the plan's AI budget used today and this week, and when each comes back (Tunis
 * time). The budget is counted in tokens on the server; the candidate sees only percentages, as Claude shows its usage.
 */
export interface Window { key: 'day' | 'week'; percent: number; resetsAt: string }
export interface UsageMe { plan: { code: string; name: string }; windows: Window[]; warning: 0 | 75 | 90 | 100 }

const LABEL: Record<Window['key'], string> = { day: 'Aujourd’hui', week: 'Cette semaine' };

/** When a window comes back: « demain à 00:00 », « lundi à 00:00 ». */
export function back(at: string): string {
  const d = new Date(at);
  const opts = { timeZone: 'Africa/Tunis' } as const;
  const day = (x: Date) => x.toLocaleDateString('fr-FR', { ...opts, year: 'numeric', month: '2-digit', day: '2-digit' });
  const hour = d.toLocaleTimeString('fr-FR', { ...opts, hour: '2-digit', minute: '2-digit' });
  if (day(d) === day(new Date(Date.now() + 86_400_000))) return `demain à ${hour}`;
  return `${d.toLocaleDateString('fr-FR', { ...opts, weekday: 'long' })} à ${hour}`;
}

/** « Utilisation de l’IA » on the dashboard: one bar per window, a share and a time. No count, no detail. */
@Component({
  selector: 'nr-ai-usage',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (me(); as m) {
      @if (m.windows.length) {
        <section class="card ai" aria-labelledby="h-ai">
          <div class="card-h"><h2 class="h16" id="h-ai">Utilisation de l’IA</h2>
            <span class="badge bd-n">Forfait {{ m.plan.name }}</span></div>
          @if (alert(); as a) { <p class="callout" [class.warn]="a.level < 100" [class.danger]="a.level === 100" role="status">{{ a.text }}</p> }
          <ul class="aiw">
            @for (w of m.windows; track w.key) {
              <li [class.w75]="w.percent >= 75 && w.percent < 90" [class.w90]="w.percent >= 90 && w.percent < 100" [class.w100]="w.percent >= 100">
                <div class="l"><b class="t13">{{ label(w.key) }}</b><span class="t13 pc">{{ w.percent }} % utilisé</span></div>
                <span class="prog" role="progressbar" [attr.aria-label]="label(w.key)" [attr.aria-valuenow]="w.percent" aria-valuemin="0" aria-valuemax="100">
                  <span [style.width.%]="w.percent"></span></span>
                <span class="c11 c-sec">Revient {{ back(w.resetsAt) }}</span>
              </li>
            }
          </ul>
          <p class="c11 c-sec note">Le chat, les CV, les offres et la voix utilisent le même budget. Tout nextrole est gratuit pour le moment.</p>
        </section>
      }
    }
  `,
  styles: `
    .ai { display: flex; flex-direction: column; gap: 10px; }
    .aiw { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 12px 20px; }
    .aiw li { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
    .l { display: flex; justify-content: space-between; gap: 8px; align-items: baseline; }
    .pc { font-variant-numeric: tabular-nums; }
    .prog { display: block; }
    .w75 .prog > span { background: #d99a1e; }
    .w90 .prog > span { background: #c46a12; }
    .w100 .prog > span { background: var(--text-danger); }
    .w100 .pc { color: var(--text-danger); }
    .note { margin: 0; }
    .callout.warn { background: var(--bg-warning); color: var(--text-warning); }
    @media (max-width: 480px) { .aiw { grid-template-columns: 1fr; } }
  `,
})
export class AiUsage {
  private readonly api = inject(Api);
  protected readonly me = signal<UsageMe | null>(null);
  protected readonly back = back;

  /** Said once: the fullest window. */
  protected readonly alert = computed(() => {
    const top = [...(this.me()?.windows ?? [])].sort((a, b) => b.percent - a.percent)[0];
    if (!top || top.percent < 75) return null;
    const when = back(top.resetsAt);
    if (top.percent >= 100) {
      return { level: 100, text: top.key === 'day' ? `Limite du jour atteinte. L’IA revient ${when}.` : `Limite de la semaine atteinte. L’IA revient ${when}.` };
    }
    return { level: top.percent >= 90 ? 90 : 75, text: `Vous avez utilisé ${top.percent} % ${top.key === 'day' ? 'du budget du jour' : 'du budget de la semaine'}.` };
  });

  constructor() {
    void this.api.get<UsageMe>('/api/ai/usage/me').then((m) => this.me.set(m)).catch(() => undefined);
  }

  protected label(key: Window['key']): string {
    return LABEL[key];
  }
}
