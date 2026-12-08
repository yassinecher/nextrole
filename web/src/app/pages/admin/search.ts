import { Component, inject, OnDestroy, signal } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { fmtDateTime, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';

interface Run {
  id: string; startedAt: string; finishedAt: string | null; byAdmin: boolean; status: 'queued' | 'running' | 'done' | 'failed';
  read: number; added: number; pages: number; log: string[] | null; sources: Record<string, number> | null;
}
interface SearchAdminView {
  counts: { jobs: number; lastDay: number; tunisia: number; world: number }; members: number; keywords: string[]; world: boolean;
  cron: string; nextRun: string | null; runs: Run[]; sources: { name: string; world: boolean; last: number | null }[]; pagesPerRun: number;
}

/** Read through Apify, never by nextrole itself. */
const APIFY = ['LinkedIn', 'Indeed'];

const STATUS: Record<Run['status'], string> = { queued: 'En attente', running: 'En cours', done: 'Terminée', failed: 'Échouée' };

/** S19: the deep search shared by every member; an admin starts a run and reads its log. */
@Component({
  selector: 'nr-admin-search',
  imports: [Icon, Confirm],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Recherche approfondie</h1>
          <p class="b13 c-sec" style="max-width: 760px">Une recherche partagée par tous les membres : les offres des sites tunisiens et des sites d’offres à distance, gardées si leur titre correspond aux mots-clés des membres. Chaque candidat les voit classées selon son CV.</p></div>
        <button class="btn btn-primary" type="button" [disabled]="running() || busy()" (click)="askRun()">
          @if (running()) { <span class="spin"></span>Recherche en cours… } @else { <svg nrIcon="search"></svg>Lancer une recherche }</button>
      </div>
      @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      @if (data(); as d) {
        <div class="grid4">
          <div class="metric"><span class="c11 c-sec">Offres</span><b class="d28">{{ d.counts.jobs }}</b>
            <span class="c11 c-sec">{{ d.counts.tunisia }} en Tunisie · {{ d.counts.world }} à distance · {{ d.counts.lastDay }} en 24 h</span></div>
          <div class="metric"><span class="c11 c-sec">Candidats</span><b class="d28">{{ d.members }}</b><span class="c11 c-sec">Avec un profil</span></div>
          <div class="metric"><span class="c11 c-sec">Mots-clés</span><b class="d28">{{ d.keywords.length }}</b><span class="c11 c-sec">{{ d.world ? 'Tunisie et monde' : 'Tunisie seulement' }}</span></div>
          <div class="metric"><span class="c11 c-sec">Prochaine recherche</span>
            <b class="h16" style="font-size: 16px">{{ d.nextRun ? fmtDateTime(d.nextRun) : 'À la main' }}</b>
            <span class="c11 c-sec">{{ when(d.cron) }}</span></div>
        </div>

        <section class="card" aria-labelledby="h-runs">
          <h2 class="h16" id="h-runs">Recherches</h2>
          <div class="tbl-box">
            <table class="tbl">
              <thead><tr><th>Début</th><th>Par</th><th>État</th><th>Lues</th><th>Nouvelles</th><th>Pages</th></tr></thead>
              <tbody>
                @for (r of d.runs; track r.id) {
                  <tr><td>{{ fmtDateTime(r.startedAt) }}</td><td>{{ r.byAdmin ? 'Admin' : 'Programmée' }}</td>
                    <td><span class="badge" [class.bd-s]="r.status === 'done'" [class.bd-w]="r.status === 'failed'" [class.bd-n]="r.status === 'running' || r.status === 'queued'">{{ STATUS[r.status] }}</span></td>
                    <td>{{ r.read }}</td><td>{{ r.added }}</td><td>{{ r.pages }}</td></tr>
                } @empty {
                  <tr><td colspan="6" class="c-sec">Aucune recherche pour l’instant.</td></tr>
                }
              </tbody>
            </table>
          </div>
        </section>

        <div class="grid2" style="gap: 20px; align-items: start">
          <section class="card" aria-labelledby="h-log">
            <h2 class="h16" id="h-log">Journal de la dernière recherche</h2>
            @if (d.runs[0]?.log?.length) {
              <pre class="mono c11" style="white-space: pre-wrap; max-height: 360px; overflow: auto; margin: 0">{{ d.runs[0].log!.join('\n') }}</pre>
            } @else { <p class="b13 c-sec">Rien à afficher.</p> }
          </section>
          <div style="display: flex; flex-direction: column; gap: 20px">
            <section class="card" aria-labelledby="h-src">
              <h2 class="h16" id="h-src">Sources</h2>
              @for (s of d.sources; track s.name) {
                <div class="row between b13"><span>{{ s.name }} <span class="c11 c-sec">· {{ kind(s) }}</span></span>
                  <span class="c11 c-sec">{{ s.last === null ? '–' : plural(s.last, 'offre', 'offres') }}</span></div>
              }
            </section>
            <section class="card" aria-labelledby="h-rules">
              <h2 class="h16" id="h-rules">Règles de lecture</h2>
              <p class="b13"><svg nrIcon="check" class="ic-12"></svg> robots.txt respecté.</p>
              <p class="b13"><svg nrIcon="check" class="ic-12"></svg> 1 requête par seconde et par site, au plus.</p>
              <p class="b13"><svg nrIcon="check" class="ic-12"></svg> {{ d.pagesPerRun }} nouvelles pages au plus par recherche.</p>
              <p class="b13"><svg nrIcon="check" class="ic-12"></svg> Seuls les titres qui correspondent aux mots-clés sont ouverts.</p>
              <p class="b13"><svg nrIcon="check" class="ic-12"></svg> LinkedIn et Indeed : seulement par Apify.</p>
            </section>
          </div>
        </div>
      } @else if (!error()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class AdminSearch implements OnDestroy {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly STATUS = STATUS;
  protected readonly data = signal<SearchAdminView | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly running = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly plural = plural;
  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    void this.load();
  }

  ngOnDestroy(): void {
    if (this.timer) clearTimeout(this.timer);
  }

  private async load(): Promise<void> {
    try {
      const d = await this.api.get<SearchAdminView>('/api/career/admin/search');
      this.data.set(d);
      this.error.set('');
      const live = d.runs.some((r) => r.status === 'running' || r.status === 'queued');
      this.running.set(live);
      if (live) this.timer = setTimeout(() => void this.load(), 4000);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected kind(s: { name: string; world: boolean }): string {
    return APIFY.includes(s.name) ? 'par Apify' : s.world ? 'monde, API publique' : 'Tunisie';
  }

  /** The schedule in words: « 0 0 6 * * * » reads « Tous les jours à 6 h ». */
  protected when(cron: string): string {
    if (cron === '-') return 'Pas de recherche automatique';
    const [, minute, hour, ...rest] = cron.split(' ');
    const every = /^(?:0|\*)\/(\d+)$/.exec(hour ?? '');
    if (minute === '0' && rest.join(' ') === '* * *') {
      if (every) return `Toutes les ${every[1]} heures`;
      if (/^\d+(,\d+)*$/.test(hour)) return `Tous les jours à ${hour.split(',').map((h) => `${h} h`).join(' et ')}`;
    }
    return `Programmée : ${cron}`;
  }

  protected askRun(): void {
    const d = this.data();
    this.ask.set({
      title: 'Lancer une recherche ?', confirm: 'Lancer',
      text: `La recherche lit les sites d’offres, ${d?.pagesPerRun ?? 80} nouvelles pages au plus, en respectant robots.txt et une requête par seconde et par site. Elle dure quelques minutes.`,
      run: async () => {
        this.busy.set(true);
        try {
          await this.api.post('/api/career/admin/search/run', {});
          this.toast.ok('Recherche lancée');
          await this.load();
        } finally {
          this.busy.set(false);
        }
      },
    });
  }
}
