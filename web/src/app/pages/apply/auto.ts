import { NgTemplateOutlet } from '@angular/common';
import { Component, OnDestroy, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDateTime, fmtDay, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { AutoItem, whenText } from './auto-item';
import { API, AutoView, BACK, GmailAccount, Item, LEFT, Left, Overview, Run, Settings } from './auto-model';
import { AutoOverview, resultText } from './auto-overview';
import { AutoSettings } from './auto-settings';
import { CompanyLook } from './company-look';

type Tab = 'a-relire' | 'prevues' | 'envoyees' | 'ecartees' | 'suivi' | 'reglages';
const TABS: Tab[] = ['a-relire', 'prevues', 'envoyees', 'ecartees', 'suivi', 'reglages'];

/**
 * « Candidatures automatiques »: every day, the offers that really fit the person's jobs are read, the best of each company
 * kept, and their CV, letter and mail written. Each waits here for a yes, then leaves from the person's own Gmail at an
 * ordinary moment of the working day.
 */
@Component({
  selector: 'nr-auto-apply',
  imports: [NgTemplateOutlet, RouterLink, Icon, Confirm, AutoItem, AutoSettings, AutoOverview, CompanyLook],
  styles: `
    .status { flex-direction: row; align-items: center; justify-content: space-between; flex-wrap: wrap; }
    .status > div { flex: 1 1 280px; min-width: 0; }
    .step-h { display: flex; align-items: center; gap: 10px; }
    .step-h .h16 { flex: 1; min-width: 0; }
    .file { display: flex; gap: 10px; align-items: center; padding: 10px 12px; border: 1px solid var(--border-default); border-radius: var(--r-md); min-width: 0; }
    .file .nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .opt { display: flex; gap: 10px; align-items: flex-start; padding: 12px; border: 1px solid var(--border-default); border-radius: var(--r-md); cursor: pointer; }
    .opt.on { border-color: var(--border-focus); background: var(--bg-brand-soft); }
    .opt input { margin: 2px 0 0; width: 16px; height: 16px; flex: none; accent-color: var(--bg-brand-emphasis); }
    .opt b { display: block; font: 600 13px/18px var(--font); }
    .list { display: flex; flex-direction: column; gap: 14px; }
    .bar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px 16px; min-height: 36px; }
    .lf { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 14px; padding: 12px 0; border-top: 1px solid var(--border-default); }
    .lf:first-of-type { border-top: 0; padding-top: 0; }
    .lf > div { flex: 1 1 280px; min-width: 0; overflow-wrap: anywhere; font: 400 13px/18px var(--font); }
    .settings { display: grid; grid-template-columns: minmax(0, 3fr) minmax(0, 2fr); gap: 16px; align-items: start; }
    @media (max-width: 1000px) { .settings { grid-template-columns: 1fr; } }
  `,
  template: `
    <main class="main">
      <div class="crumb"><a routerLink="/app/candidatures"><svg nrIcon="arrow-left" class="ic-12"></svg> Mes candidatures</a></div>
      <div class="ph"><div class="hd">
        <h1 class="d28">Candidatures automatiques</h1>
        <p class="b13 c-sec" style="max-width: 720px">Chaque jour, nextrole lit les offres, garde celles qui vont vraiment avec votre profil, et prépare le CV, la lettre et l’e-mail. Vous approuvez, l’e-mail part de votre Gmail.</p>
      </div></div>

      @if (notice(); as n) {
        <p class="callout" style="margin: 0" [class.brand]="n.ok" [class.warn]="!n.ok" role="status"><svg [nrIcon]="n.ok ? 'check' : 'info'"></svg>{{ n.text }}</p>
      }

      @if (view(); as v) {
        @if (setup()) {
          <div class="cols">
            <div class="mc">
              <ng-container [ngTemplateOutlet]="gmailCard" />
              <ng-container [ngTemplateOutlet]="cvCard" />
              <nr-auto-settings [view]="v" [setup]="true" [busy]="busy()" (save)="save(v, $event)" />
            </div>
            <aside class="sc">
              <section class="card" aria-labelledby="h-how">
                <h2 class="h16" id="h-how">Comment ça marche</h2>
                <span class="li b13"><svg nrIcon="search"></svg>Chaque jour, nous lisons le texte des offres, pas seulement leur titre.</span>
                <span class="li b13"><svg nrIcon="building"></svg>Nous cherchons l’adresse de recrutement dans l’offre, puis sur le site officiel de l’entreprise. Nous n’en devinons aucune.</span>
                <span class="li b13"><svg nrIcon="file-text"></svg>Pour chaque offre : votre CV adapté, une lettre et un e-mail. Rien n’est inventé.</span>
                <span class="li b13"><svg nrIcon="check"></svg>Vous approuvez. L’e-mail part aux heures de bureau.</span>
              </section>
              <section class="card" aria-labelledby="h-safe">
                <h2 class="h16" id="h-safe">Votre Gmail reste à vous</h2>
                <span class="li b13"><svg nrIcon="shield"></svg>nextrole peut seulement envoyer. Il ne lit aucun message.</span>
                <span class="li b13"><svg nrIcon="shield"></svg>Jamais deux fois pour le même poste, et 3 postes au plus par entreprise.</span>
                <span class="li b13"><svg nrIcon="shield"></svg>Vous arrêtez quand vous voulez.</span>
                <a class="c11" routerLink="/confidentialite">Lire la page Confidentialité</a>
              </section>
            </aside>
          </div>
        } @else {
          <section class="card status" aria-label="État">
            <div>
              <b class="t14">
                @if (v.running) { Recherche en cours… }
                @else if (!v.settings.enabled) { La recherche du jour est arrêtée }
                @else if (v.missing.length) { En pause : {{ missingText() }} }
                @else if (v.nextRunAt) { Prochaine recherche : {{ soon(v.nextRunAt) }} }
                @else { La recherche du jour est active }
              </b>
              <p class="c11 c-sec" style="margin: 2px 0 0" aria-live="polite">{{ v.running ? 'Nous lisons les offres une par une. Cela prend quelques minutes ; vous pouvez quitter la page.' : lastText() }}</p>
            </div>
            <div class="row wrap" style="flex: 0 0 auto; gap: 8px">
              <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy() || v.running" (click)="toggle(v)">
                <svg [nrIcon]="v.settings.enabled ? 'pause' : 'play'"></svg>{{ v.settings.enabled ? 'Arrêter' : 'Activer' }}</button>
              <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || v.running || v.missing.length > 0" (click)="run()">
                @if (v.running) { <span class="spin"></span>En cours… } @else { <svg nrIcon="search"></svg>Chercher maintenant }</button>
            </div>
          </section>

          <div class="tabs" role="tablist" aria-label="Candidatures automatiques">
            @for (t of tabs(); track t.id) {
              <button class="tab" type="button" role="tab" style="cursor: pointer" [id]="'t-' + t.id" aria-controls="panel" [attr.aria-selected]="tab() === t.id" [class.is-active]="tab() === t.id" (click)="show(t.id)">{{ t.label }}@if (t.n) { <span class="n">{{ t.n }}</span> }</button>
            }
          </div>

          <div id="panel" role="tabpanel" [attr.aria-labelledby]="'t-' + tab()">
            @switch (tab()) {
              @case ('a-relire') {
                <div class="list">
                  @if (recommended().length) {
                    <p class="callout" style="margin: 0"><svg nrIcon="external"></svg><span><b>{{ recommended().length }} offre{{ recommended().length > 1 ? 's' : '' }} sans adresse e-mail</b> : {{ recommended().length > 1 ? 'elles ne peuvent pas partir' : 'elle ne peut pas partir' }} en automatique. Le CV et la lettre sont prêts : postulez vous-même depuis <a routerLink="/app/offres" [queryParams]="{ vue: 'recommandees' }">Offres › Recommandées</a>.</span></p>
                  }
                  @if (ready().length > 1) {
                    <div class="bar">
                      <label class="check"><input type="checkbox" [checked]="picked().length === ready().length" [indeterminate]="picked().length > 0 && picked().length < ready().length" (change)="pickAll()" />Tout sélectionner</label>
                      <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || !picked().length" (click)="approve()">@if (busy() === 'approve') { <span class="spin"></span> } @else { <svg nrIcon="check"></svg> }Approuver la sélection ({{ picked().length }})</button>
                    </div>
                  }
                  @for (i of todo(); track i.id) {
                    <nr-auto-item [item]="i" [selectable]="ready().length > 1 && selectable(i)" [selected]="selected().has(i.id)" (select)="pick(i, $event)" (saved)="replace($event)" (refresh)="refresh()" />
                  } @empty {
                    <div class="empty"><b>{{ v.running ? 'Les premières candidatures arrivent bientôt' : 'Rien à relire' }}</b>
                      <span>{{ v.running ? 'Chaque dossier s’affiche ici dès qu’il est prêt.' : 'Les prochaines candidatures préparées vous attendront ici.' }}</span></div>
                  }
                  <nr-company-look />
                </div>
              }
              @case ('prevues') {
                <div class="list">
                  @for (i of planned(); track i.id) { <nr-auto-item [item]="i" (saved)="replace($event)" (refresh)="refresh()" /> }
                  @empty { <div class="empty"><b>Aucun départ prévu</b><span>Les candidatures que vous approuvez attendent ici leur moment, aux heures de bureau.</span></div> }
                </div>
              }
              @case ('envoyees') {
                <div class="list">
                  @for (i of sent(); track i.id) { <nr-auto-item [item]="i" (saved)="replace($event)" (refresh)="refresh()" /> }
                  @empty { <div class="empty"><b>Rien d’envoyé pour l’instant</b><span>Vos candidatures parties s’affichent ici, avec le CV et la lettre envoyés.</span></div> }
                </div>
              }
              @case ('ecartees') {
                <section class="card" aria-labelledby="h-left">
                  <div><h2 class="h16" id="h-left">Offres écartées, et pourquoi</h2>
                    <p class="b13 c-sec" style="margin: 2px 0 0">Les offres proches de vos métiers que nous n’avons pas gardées. Vous n’êtes pas d’accord ? Préparez-les quand même.</p></div>
                  @if (left(); as l) {
                    @if (l.length) {
                      <div>
                        @for (o of l; track o.jobId) {
                          <div class="lf"><div><b>{{ o.title }}</b> <span class="c-sec">· {{ o.company || 'Entreprise non précisée' }}@if (o.location) { · {{ o.location }} }</span><br>
                              <span class="row wrap" style="gap: 4px 8px; margin-top: 4px"><span class="badge bd-n">{{ LEFT[o.reason] ?? 'Écartée' }}</span><span class="c11 c-sec">{{ o.detail }}</span></span></div>
                            <span class="row wrap" style="gap: 6px"><a class="btn btn-ghost btn-sm" [href]="o.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>{{ o.source }}</a>
                              @if (o.reason !== 'duplicate') { <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="prepare(o)">@if (busy() === o.jobId) { <span class="spin"></span>Préparation… } @else { Préparer quand même }</button> }</span></div>
                        }
                      </div>
                    } @else { <p class="b13 c-sec" style="margin: 0">Aucune ces 30 derniers jours.</p> }
                  } @else { <div class="loading"><span class="spin"></span>Chargement…</div> }
                </section>
                @if (skipped().length) {
                  <section class="card" aria-labelledby="h-skip" style="margin-top: 16px">
                    <h2 class="h16" id="h-skip">Passées par vous</h2>
                    <div>@for (i of skipped(); track i.id) { <div class="lf"><div><b>{{ i.title }}</b> <span class="c-sec">· {{ i.company || 'Entreprise non précisée' }}</span></div><span class="c11 c-sec">{{ fmtDay(i.createdAt) }} @if (i.applicationId) { <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="restore(i)">@if (busy() === i.id) { <span class="spin"></span> } Remettre en attente</button> }</span></div> }</div>
                  </section>
                }
              }
              @case ('suivi') {
                @if (overview(); as o) { <nr-auto-overview [overview]="o" [runs]="runs()" /> } @else { <div class="loading sk"><span class="spin"></span>Chargement…</div> }
              }
              @case ('reglages') {
                <div class="settings">
                  <nr-auto-settings [view]="v" [busy]="busy()" (save)="save(v, $event)" />
                  <div class="list"><ng-container [ngTemplateOutlet]="cvCard" /><ng-container [ngTemplateOutlet]="gmailCard" /></div>
                </div>
              }
            }
          </div>
        }

        <ng-template #gmailCard>
          <section class="card" aria-labelledby="h-gmail">
            <div class="step-h"><h2 class="h16" id="h-gmail">{{ setup() ? '1. ' : '' }}Votre Gmail</h2>
              @if (v.gmail.connected && !v.gmail.broken) { <span class="badge bd-s">Connecté</span> } @else if (v.gmail.broken) { <span class="badge bd-w">À reconnecter</span> }</div>
            @if (!v.gmail.available) {
              <p class="b13 c-sec" style="margin: 0">La connexion Gmail n’est pas encore ouverte sur nextrole.</p>
            } @else if (v.gmail.connected && !v.gmail.broken) {
              <p class="b13" style="margin: 0; overflow-wrap: anywhere">{{ gmail()?.email }}<br><span class="c11 c-sec">{{ v.gmail.sentToday }} / {{ v.gmail.dailyLimit }} e-mails envoyés aujourd’hui</span></p>
              <div class="row wrap" style="gap: 8px">
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="test()">@if (busy() === 'test') { <span class="spin"></span>Envoi… } @else { <svg nrIcon="send"></svg>M’envoyer un test }</button>
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="disconnect()">Déconnecter</button>
              </div>
            } @else {
              <p class="b13" style="margin: 0">{{ v.gmail.broken ? 'Google a fermé l’accès. Reconnectez votre Gmail pour continuer.' : 'Vos candidatures partent de votre adresse. nextrole peut seulement envoyer, il ne lit aucun message.' }}</p>
              <p class="c11 c-sec" style="margin: 0">Sur la page de Google, cochez « Envoyer des e-mails en votre nom ».</p>
              <div><button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="connect()">@if (busy() === 'connect') { <span class="spin"></span>Ouverture… } @else { <svg nrIcon="mail"></svg>{{ v.gmail.broken ? 'Reconnecter Gmail' : 'Connecter Gmail' }} }</button></div>
            }
          </section>
        </ng-template>

        <ng-template #cvCard>
          <section class="card" aria-labelledby="h-cv">
            <h2 class="h16" id="h-cv">{{ setup() ? '2. ' : '' }}Le CV qui part</h2>
            @if (v.missing.includes('cv')) {
              <p class="callout warn" role="note" style="margin: 0"><svg nrIcon="info"></svg><span>Tout vient de votre CV nextrole. <a routerLink="/app/profil/cv">Créez-le d’abord</a>.</span></p>
            }
            <fieldset class="field" style="gap: 8px"><legend class="sr-only">Le CV qui part</legend>
              <label class="opt" [class.on]="v.settings.cvMode === 'tailored'"><input type="radio" name="cvMode" [checked]="v.settings.cvMode === 'tailored'" [disabled]="!!busy()" (change)="cvMode(v, 'tailored')" /><span><b>Adapté à chaque offre</b><span class="c11 c-sec">Une page tirée de votre CV : l’utile pour cette offre d’abord. Rien n’est inventé.</span></span></label>
              <label class="opt" [class.on]="v.settings.cvMode === 'file'"><input type="radio" name="cvMode" [checked]="v.settings.cvMode === 'file'" [disabled]="!!busy()" (change)="cvMode(v, 'file')" /><span><b>Mon propre PDF</b><span class="c11 c-sec">Le même fichier pour toutes les offres.</span></span></label>
            </fieldset>
            @if (v.settings.cvMode === 'file') {
              @if (v.cvPdf; as f) {
                <div class="file"><svg nrIcon="file-text"></svg><span class="nm b13" [title]="f.name">{{ f.name }}</span><span class="c11 c-sec">{{ ko(f.size) }}</span></div>
              }
              <div class="row wrap" style="gap: 8px">
                <label class="btn btn-sm" [class.btn-primary]="!v.cvPdf" [class.btn-secondary]="!!v.cvPdf">
                  @if (busy() === 'cv') { <span class="spin"></span>Envoi… } @else { <svg nrIcon="upload"></svg>{{ v.cvPdf ? 'Remplacer' : 'Ajouter mon PDF' }} }
                  <input class="sr-only" type="file" accept="application/pdf,.pdf" [disabled]="!!busy()" (change)="upload($event)" /></label>
                @if (v.cvPdf) {
                  <a class="btn btn-ghost btn-sm" href="/api/career/auto-apply/cv" download>Télécharger</a>
                  <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="removeCv()">Retirer</button>
                }
              </div>
              <span class="hint">PDF, 2 Mo au plus.</span>
            }
          </section>
        </ng-template>
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
      <nr-confirm [(ask)]="ask" />
    </main>
  `,
})
export class AutoApply implements OnDestroy {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  protected readonly LEFT = LEFT;
  protected readonly fmtDay = fmtDay;

  protected readonly view = signal<AutoView | null>(null);
  protected readonly items = signal<Item[]>([]);
  protected readonly gmail = signal<GmailAccount | null>(null);
  protected readonly overview = signal<Overview | null>(null);
  protected readonly runs = signal<Run[]>([]);
  protected readonly left = signal<Left[] | null>(null);
  protected readonly error = signal('');
  protected readonly notice = signal<{ ok: boolean; text: string } | null>(null);
  protected readonly busy = signal<string | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly tab = signal<Tab>('a-relire');
  protected readonly selected = signal<ReadonlySet<string>>(new Set());

  private readonly with = (...status: Item['status'][]) => this.items().filter((i) => status.includes(i.status));
  /** What can leave by e-mail; the offers without an address are recommendations, on the Offres page. */
  protected readonly todo = computed(() => this.with('review', 'failed', 'sending').filter((i) => i.channel !== 'site'));
  protected readonly recommended = computed(() => this.with('review', 'failed').filter((i) => i.channel === 'site'));
  protected readonly planned = computed(() => this.with('planned').sort((a, b) => (a.sendAt ?? '').localeCompare(b.sendAt ?? '')));
  protected readonly sent = computed(() => this.with('sent').sort((a, b) => (b.sentAt ?? '').localeCompare(a.sentAt ?? '')));
  protected readonly skipped = computed(() => this.with('skipped'));
  /** The mails that only wait for a yes: one click approves them together. */
  protected readonly ready = computed(() => this.todo().filter((i) => this.selectable(i)));
  protected readonly picked = computed(() => this.ready().filter((i) => this.selected().has(i.id)));
  protected readonly tabs = computed<{ id: Tab; label: string; n: number }[]>(() => [
    { id: 'a-relire', label: 'À relire', n: this.todo().length },
    { id: 'prevues', label: 'Prévues', n: this.planned().length },
    { id: 'envoyees', label: 'Envoyées', n: this.sent().length },
    { id: 'ecartees', label: 'Écartées', n: 0 },
    { id: 'suivi', label: 'Suivi', n: 0 },
    { id: 'reglages', label: 'Réglages', n: 0 },
  ]);
  /** The first visit: the steps come first, until everything is there. */
  protected readonly setup = computed(() => {
    const v = this.view();
    return !!v && !v.settings.enabled && !v.lastRunAt && !this.items().length;
  });

  private timer: ReturnType<typeof setInterval> | null = null;

  constructor() {
    const query = this.route.snapshot.queryParamMap;
    const tab = query.get('onglet') as Tab;
    if (TABS.includes(tab)) this.tab.set(tab);
    const back = query.get('gmail');
    if (back) {
      this.notice.set(back === 'ok' ? { ok: true, text: 'Votre Gmail est connecté.' }
        : { ok: false, text: BACK[back] ?? 'Google n’a pas répondu comme prévu. Réessayez.' });
      void this.router.navigate([], { relativeTo: this.route, queryParams: {}, replaceUrl: true });
    }
    void this.load();
  }

  ngOnDestroy(): void {
    this.follow(false);
  }

  private async load(): Promise<void> {
    try {
      const [view, items] = await Promise.all([this.api.get<AutoView>(API), this.api.get<Item[]>(`${API}/items`)]);
      this.items.set(items);
      this.take(view);
      this.api.get<GmailAccount>('/api/account/gmail').then((g) => this.gmail.set(g), () => undefined);
      void this.loadTab();
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  /** What only one tab needs is asked when it opens. */
  private async loadTab(): Promise<void> {
    try {
      if (this.tab() === 'ecartees') this.left.set(await this.api.get<Left[]>(`${API}/left`));
      if (this.tab() === 'suivi') {
        const [o, runs] = await Promise.all([this.api.get<Overview>(`${API}/overview`), this.api.get<Run[]>(`${API}/runs`)]);
        this.overview.set(o);
        this.runs.set(runs);
      }
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected show(tab: Tab): void {
    this.tab.set(tab);
    void this.router.navigate([], { relativeTo: this.route, queryParams: { onglet: tab === 'a-relire' ? null : tab }, replaceUrl: true });
    void this.loadTab();
  }

  private take(view: AutoView): void {
    this.view.set(view);
    this.follow(view.running);
  }

  /** While a search is on, the page asks every 4 seconds. */
  private follow(on: boolean): void {
    if (on && !this.timer) {
      this.timer = setInterval(() => void this.refresh(), 4000);
    } else if (!on && this.timer) {
      clearInterval(this.timer);
      this.timer = null;
      void this.loadTab();
    }
  }

  protected async refresh(): Promise<void> {
    try {
      const [view, items] = await Promise.all([this.api.get<AutoView>(API), this.api.get<Item[]>(`${API}/items`)]);
      this.items.set(items);
      this.take(view);
    } catch {
      // The next tick asks again.
    }
  }

  /** One action at a time: its name shows which button waits. */
  private async act(name: string, work: () => Promise<void>): Promise<void> {
    if (this.busy()) return;
    this.busy.set(name);
    try {
      await work();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }

  // ---------------------------------------------------------------- Gmail and the CV

  protected connect(): Promise<void> {
    return this.act('connect', async () => {
      const { url } = await this.api.post<{ url: string }>('/api/account/gmail/connect');
      window.location.assign(url);
    });
  }

  protected test(): Promise<void> {
    return this.act('test', async () => {
      await this.api.post('/api/account/gmail/test');
      this.toast.ok('E-mail de test envoyé. Regardez votre boîte Gmail.');
      await this.refresh();
    });
  }

  protected disconnect(): void {
    this.ask.set({
      title: 'Déconnecter Gmail ?', text: 'nextrole ne pourra plus envoyer vos candidatures. Vous pourrez reconnecter votre Gmail plus tard.',
      confirm: 'Déconnecter', danger: true,
      run: async () => {
        await this.api.delete('/api/account/gmail');
        this.gmail.set(null);
        await this.refresh();
      },
    });
  }

  protected cvMode(v: AutoView, cvMode: Settings['cvMode']): void {
    if (v.settings.cvMode === cvMode) return;
    // Without a file yet, the daily search stops until there is one
    const enabled = v.settings.enabled && (cvMode === 'tailored' || !!v.cvPdf);
    void this.put({ ...v.settings, cvMode, enabled }, cvMode === 'tailored' ? 'Votre CV sera adapté à chaque offre.' : v.cvPdf ? 'Votre PDF partira avec chaque e-mail.'
      : v.settings.enabled ? 'Ajoutez votre PDF, puis réactivez la recherche du jour.' : 'Ajoutez votre PDF.');
  }

  protected async upload(e: Event): Promise<void> {
    const input = e.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    if (file.size > 2 * 1024 * 1024) {
      this.toast.error('Le fichier dépasse 2 Mo : enregistrez un PDF plus léger.');
      return;
    }
    await this.act('cv', async () => {
      const data = new FormData();
      data.append('file', file, file.name);
      this.take(await this.api.post<AutoView>(`${API}/cv`, data));
      this.toast.ok('CV ajouté.');
    });
  }

  protected removeCv(): void {
    this.ask.set({
      title: 'Retirer ce CV ?', text: 'La recherche du jour s’arrête jusqu’à ce que vous ajoutiez un autre PDF, ou que vous choisissiez le CV adapté.', confirm: 'Retirer', danger: true,
      run: async () => this.take(await this.api.delete<AutoView>(`${API}/cv`)),
    });
  }

  // ---------------------------------------------------------------- the choices

  protected save(v: AutoView, s: Settings): void {
    const go = () => this.put(s, s.enabled && !v.settings.enabled ? 'C’est parti. La première recherche commence dans quelques minutes.' : 'Enregistré.');
    if (s.mode === 'auto' && v.settings.mode !== 'auto') {
      this.ask.set({
        title: 'Envoyer sans relire ?',
        text: 'Vos candidatures partiront seules de votre Gmail, avec votre CV et la lettre, à l’adresse de recrutement trouvée. Si quelque chose est à vérifier, l’e-mail vous attend. Vous pouvez arrêter à tout moment.',
        confirm: 'Oui, envoyer automatiquement', run: go,
      });
    } else {
      void go();
    }
  }

  protected toggle(v: AutoView): void {
    if (!v.settings.enabled && v.missing.length) {
      this.toast.error(`Il reste : ${this.missingText()}.`);
      return;
    }
    void this.put({ ...v.settings, enabled: !v.settings.enabled }, v.settings.enabled ? 'Recherche du jour arrêtée.' : 'Recherche du jour activée.');
  }

  private put(s: Settings, done: string): Promise<void> {
    return this.act('save', async () => {
      this.take(await this.api.put<AutoView>(API, s));
      this.notice.set(null);
      this.toast.ok(done);
      // New hours move the planned mails
      this.items.set(await this.api.get<Item[]>(`${API}/items`));
    });
  }

  protected run(): Promise<void> {
    return this.act('run', async () => this.take(await this.api.post<AutoView>(`${API}/run`)));
  }

  // ---------------------------------------------------------------- the applications

  protected selectable(i: Item): boolean {
    return i.channel === 'mail' && (i.status === 'review' || i.status === 'failed') && !i.error && !i.checkWords.length;
  }

  protected pick(i: Item, on: boolean): void {
    this.selected.update((s) => {
      const next = new Set(s);
      if (on) next.add(i.id);
      else next.delete(i.id);
      return next;
    });
  }

  protected pickAll(): void {
    this.selected.set(this.picked().length === this.ready().length ? new Set() : new Set(this.ready().map((i) => i.id)));
  }

  protected approve(): Promise<void> {
    return this.act('approve', async () => {
      const done = await this.api.post<Item[]>(`${API}/items/approve`, { ids: this.picked().slice(0, 30).map((i) => i.id) });
      const by = new Map(done.map((i) => [i.id, i]));
      this.items.update((all) => all.map((x) => by.get(x.id) ?? x));
      this.selected.set(new Set());
      this.toast.ok(done.length ? `${plural(done.length, 'candidature prévue', 'candidatures prévues')}, chacune à son moment.` : 'Rien à approuver.');
    });
  }

  protected replace(item: Item): void {
    this.items.update((all) => all.map((x) => (x.id === item.id ? item : x)));
    this.pick(item, false);
  }

  /** A skipped application waits again for the person's yes. */
  protected restore(i: Item): Promise<void> {
    return this.act(i.id, async () => {
      const item = await this.api.post<Item>(`${API}/items/${i.id}/restore`);
      this.items.update((all) => [item, ...all.filter((x) => x.id !== item.id)]);
      this.toast.ok(item.channel === 'site' ? 'Sans adresse e-mail : elle est dans Offres › Recommandées.' : 'Remise en attente : relisez-la.');
      this.show('a-relire');
    });
  }

  protected prepare(o: Left): Promise<void> {
    return this.act(o.jobId, async () => {
      const item = await this.api.post<Item>(`${API}/offers/${o.jobId}`);
      this.items.update((all) => [item, ...all.filter((x) => x.id !== item.id)]);
      this.left.update((l) => l && l.filter((x) => x.jobId !== o.jobId));
      this.toast.ok('La candidature est prête : relisez-la.');
      this.show('a-relire');
    });
  }

  // ---------------------------------------------------------------- texts

  protected missingText(): string {
    const names: Record<string, string> = { gmail: 'connectez Gmail', cv: 'créez votre CV', cv_pdf: 'ajoutez votre CV en PDF', keywords: 'choisissez un métier' };
    return (this.view()?.missing ?? []).map((m) => names[m]).join(', ');
  }

  protected soon(at: string): string {
    return new Date(at).getTime() <= Date.now() + 60_000 ? 'dans quelques minutes' : whenText(at);
  }

  protected lastText(): string {
    const v = this.view();
    if (!v?.lastResult || !v.lastRunAt) return 'La première recherche n’a pas encore eu lieu.';
    const r = v.lastResult;
    // Nothing new to answer: say when new offers come, so the person does not search again for nothing
    const next = r.status === 'done' && !r.offers && v.nextOffersAt
      ? ` Les sites d’emploi sont relus ${whenText(v.nextOffersAt)} : une recherche avant cette heure retrouve les mêmes offres.` : '';
    return `Le ${fmtDateTime(v.lastRunAt)} : ${resultText(r)}${next}`;
  }

  protected ko(size: number): string {
    return size >= 1024 * 1024 ? `${(size / 1024 / 1024).toFixed(1).replace('.', ',')} Mo` : `${Math.max(1, Math.round(size / 1024))} Ko`;
  }
}
