import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDay, initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CompanyLook } from './company-look';
import { CONTRACT_LABEL, COUNTRY_LABEL, CompanyFile, CompanyPage, Contract, Detail, Insight, MODE_LABEL, Ranked, STAGE_LABEL, Stage } from './model';
import { OwnAddress } from './own-address';
import { JobCard } from './search';

/** Why a spontaneous application is or is not a good idea, in a few words; the server gives the sentence. */
const ANSWER: Record<string, string> = {
  ok: 'Elle vous correspond', vacancy: 'Elle a une offre pour vous', contacted: 'Déjà contactée', no_match: 'Loin de votre CV',
  no_address: 'Pas d’adresse', no_cv: 'Il manque votre CV', no_job: 'Il manque votre métier',
};

/**
 * An employer's page: what its site says it does, where it takes applications and from which page we know, its open offers, what
 * the person already sent, and « Candidature spontanée » when its work really fits their CV. Nothing about its employees.
 */
@Component({
  selector: 'nr-company',
  imports: [FormsModule, RouterLink, Icon, JobCard, CompanyLook, OwnAddress],
  styles: `
    .cp-head { display: flex; flex-wrap: wrap; align-items: center; gap: 16px; }
    .cp-head h1 { margin: 0; overflow-wrap: anywhere; }
    .cp-facts { display: grid; grid-template-columns: repeat(auto-fill, minmax(180px, 1fr)); gap: 14px 24px; margin: 0; }
    .cp-facts dt { font: 600 12px/16px var(--font); color: var(--text-secondary); }
    .cp-facts dd { margin: 2px 0 0; font: 400 14px/20px var(--font); color: var(--text-primary); overflow-wrap: anywhere; }
    .cp-list { display: flex; flex-direction: column; gap: 12px; }
    .sk { display: flex; flex-wrap: wrap; gap: 6px; }
    .t { display: inline-flex; align-items: center; gap: 4px; min-height: 24px; padding: 2px 8px; border-radius: var(--r-sm); font: 500 12px/16px var(--font); border: 1px solid var(--border-default); color: var(--text-secondary); }
    .t.ok { border-color: transparent; background: var(--bg-success); color: var(--text-brand); }
    .a { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; padding: 11px 0; border-top: 1px solid var(--border-default); font: 400 13px/18px var(--font); }
    .a:first-child { border-top: 0; padding-top: 0; }
    .a > div { flex: 1 1 200px; min-width: 0; overflow-wrap: anywhere; }
  `,
  template: `
    <main class="main">
      <a class="btn btn-ghost btn-sm" routerLink="/app/offres" style="align-self: flex-start"><svg nrIcon="arrow-left"></svg>Offres</a>
      @if (loaded() && (page() || file())) {
        @let c = page();
        @let f = file();
        <section class="card" aria-labelledby="h-co" style="gap: 18px">
          <div class="cp-head">
            <span class="av av-l" aria-hidden="true">{{ initials(name()) }}</span>
            <div style="flex: 1; min-width: 0">
              <h1 class="d28" id="h-co">{{ name() }}</h1>
              <p class="b13 c-sec" style="margin: 2px 0 0">{{ f?.industry || (c ? plural(c.offers, 'offre trouvée', 'offres trouvées') + ' ces dernières semaines' : 'Aucune offre en ce moment') }}</p>
            </div>
            @if (f?.site) { <a class="btn btn-secondary btn-sm" [href]="f!.site" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Son site</a> }
          </div>
          @if (f?.about) { <p class="b13" style="margin: 0; max-width: 720px">{{ f!.about }}</p> }
          @if (f?.technologies?.length) {
            <div><span class="c11m c-sec">Ses outils et savoir-faire</span>
              <span class="sk" style="margin-top: 6px">@for (t of f!.technologies; track t) { <span class="t" [class.ok]="f!.shown.includes(t)" [attr.title]="f!.shown.includes(t) ? 'Dans votre CV' : 'Pas dans votre CV'">@if (f!.shown.includes(t)) { <svg nrIcon="check" class="ic-12"></svg> }{{ t }}</span> }</span>
              @if (f!.shown.length) { <span class="c11 c-sec" style="display: block; margin-top: 6px">{{ f!.shown.length }} sur {{ f!.technologies.length }} dans votre CV.</span> }</div>
          }
          <dl class="cp-facts">
            @if (f?.roles?.length) { <div><dt>Métiers qu’elle emploie</dt><dd>{{ f!.roles.join(', ') }}</dd></div> }
            @if (c) {
              @if (c.places.length) { <div><dt>Lieux</dt><dd>{{ c.places.join(', ') }}</dd></div> }
              @if (c.countries.length) { <div><dt>Pays</dt><dd>{{ countries(c) }}</dd></div> }
              @if (c.contracts.length) { <div><dt>Contrats proposés</dt><dd>{{ contracts(c) }}</dd></div> }
              @if (c.modes.length) { <div><dt>Mode de travail</dt><dd>{{ modes(c) }}</dd></div> }
              <div><dt>Publiée sur</dt><dd>{{ c.sources.join(', ') }}</dd></div>
              @if (c.firstSeen) { <div><dt>Vue pour la première fois</dt><dd>{{ fmtDay(c.firstSeen) }}</dd></div> }
            }
          </dl>
        </section>

        <div class="cols">
          <div class="mc">
            <h2 class="h16" style="margin: 0">Ses offres</h2>
            @if (c?.items?.length) {
              <div class="cp-list">
                @for (j of c!.items; track j.id) {
                  <nr-job-card [job]="j" [busy]="adding() === j.id" [explaining]="explaining() === j.id" (add)="add($event)" (explain)="explain($event)" />
                }
              </div>
            } @else {
              <div class="empty"><b>Aucune offre en ce moment</b><span>Les sites d’emploi n’en ont pas. Nous pouvons chercher celles qu’elle publie sur son propre site.</span>
                <button class="btn btn-secondary btn-sm" type="button" style="align-self: flex-start" [disabled]="!!busy()" (click)="look()">@if (busy() === 'look') { <span class="spin"></span>Nous cherchons… } @else { <svg nrIcon="search"></svg>Chercher ses offres }</button></div>
            }
          </div>
          <aside class="sc">
            @if (f) {
              @let s = f.spontaneous;
              <section class="card" aria-labelledby="h-sp">
                <div class="row between wrap"><h2 class="h16" id="h-sp">Candidature spontanée</h2>
                  <span class="badge" [class.bd-s]="s.possible" [class.bd-n]="!s.possible">{{ ANSWER[s.reason] ?? '' }}</span></div>
                <p class="b13" style="margin: 0">{{ s.text }}</p>
                @if (canWrite() || (s.reason === 'no_address' && f.checkedAt)) {
                  @if (s.titles.length > 1) {
                    <label class="field"><span class="lbl">Pour quel métier ?</span><span class="sel"><select name="title" [ngModel]="title()" (ngModelChange)="title.set($event)">
                      @if (!s.title) { <option value="">Choisissez</option> }
                      @for (t of titles(); track t) { <option [value]="t">{{ t }}</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                  } @else if (title()) { <p class="b13" style="margin: 0">Métier proposé : <b>{{ title() }}</b></p> }
                }
                @if (canWrite()) {
                  <button class="btn btn-primary" type="button" [disabled]="!!busy() || !title()" (click)="write()">@if (busy() === 'write') { <span class="spin"></span>Nous écrivons le CV, la lettre et l’e-mail… } @else { <svg nrIcon="mail"></svg>Préparer la candidature }</button>
                  <p class="hint" style="margin: 0">Rien ne part : elle vous attendra dans « À relire ».</p>
                }
                @switch (s.reason) {
                  @case ('no_address') {
                    <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="look()">@if (busy() === 'look') { <span class="spin"></span>Nous lisons son site… } @else { <svg nrIcon="search"></svg>{{ f.checkedAt ? 'Chercher encore' : 'Chercher l’adresse' }} }</button>
                    @if (f.checkedAt) { <nr-own-address [company]="f.name" label="Préparer la candidature" [working]="busy() === 'own'" [blocked]="!!busy() || !title()" (use)="write($event)" /> }
                  }
                  @case ('no_cv') { <a class="btn btn-secondary btn-sm" routerLink="/app/profil">Créer mon CV</a> }
                  @case ('no_job') { <a class="btn btn-secondary btn-sm" routerLink="/app/metiers">Choisir un métier</a> }
                }
              </section>

              <section class="card" aria-labelledby="h-ct">
                <h2 class="h16" id="h-ct">Contacts de recrutement</h2>
                @if (f.contacts.length) {
                  <div>@for (x of f.contacts; track x.email) {
                    <div class="a"><div><b>{{ x.email }}</b><br><span class="c11 c-sec">{{ x.kind === 'recruitment' ? 'Recrutement' : 'Contact général' }} ·
                      @switch (x.source) { @case ('offer') { donnée par une offre } @default { lue sur <a [href]="x.sourceUrl" target="_blank" rel="noopener noreferrer">{{ x.source === 'web' ? 'une page publique' : 'son site' }}</a> } } · {{ fmtDay(x.foundAt) }}</span></div>
                      <span class="badge" [class.bd-s]="x.status === 'published'" [class.bd-w]="x.status !== 'published'">{{ x.status === 'published' ? 'Publiée' : x.status === 'to_check' ? 'À vérifier' : 'E-mail revenu' }}</span></div>
                  }</div>
                } @else { <p class="b13 c-sec" style="margin: 0">{{ f.checkedAt ? NOTHING[f.status ?? ''] ?? 'Aucune adresse trouvée.' : 'Nous n’avons pas encore cherché.' }}</p> }
                <p class="hint" style="margin: 0">Seulement des adresses publiées. Nous n’en devinons aucune.@if (f.checkedAt) { Vérifié le {{ fmtDay(f.checkedAt) }}. }</p>
                @if (s.reason !== 'no_address') { <button class="btn btn-ghost btn-sm" type="button" style="align-self: flex-start" [disabled]="!!busy()" (click)="look()">@if (busy() === 'look') { <span class="spin"></span>Nous lisons son site… } @else { <svg nrIcon="refresh"></svg>{{ f.readAt ? 'Relire son site' : 'Lire son site' }} }</button> }
              </section>

              <section class="card" aria-labelledby="h-hi">
                <h2 class="h16" id="h-hi">Vos échanges</h2>
                @if (f.history.length) {
                  <p class="b13 c-sec" style="margin: 0">{{ f.lastContact ? 'Dernier envoi le ' + fmtDay(f.lastContact) + '.' : 'Rien n’est encore parti.' }}</p>
                  <div>@for (h of f.history; track h.id) {
                    <div class="a"><div><a [routerLink]="['/app/candidatures', h.id]"><b>{{ h.title }}</b></a><br><span class="c11 c-sec">{{ h.type === 'spontaneous' ? 'Candidature spontanée' : 'Réponse à une offre' }} · {{ h.sentAt ? 'envoyée le ' + fmtDay(h.sentAt) : 'préparée le ' + fmtDay(h.createdAt) }}</span></div>
                      <span class="badge bd-n">{{ stage(h.stage) }}</span></div>
                  }</div>
                } @else { <p class="b13 c-sec" style="margin: 0">Vous n’avez pas encore écrit à cette entreprise.</p> }
              </section>
            }
          </aside>
        </div>
        <p class="c11 c-sec">Cette page réunit ce que disent ses offres et son site public. nextrole ne cherche pas ses employés.</p>
      } @else if (error()) {
        <div class="card" role="alert" style="display: flex; flex-direction: column; gap: 10px; align-items: flex-start">
          <h1 class="h16">La page n’a pas pu être chargée</h1>
          <p class="b13 c-sec">{{ error() }}</p>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()"><svg nrIcon="refresh"></svg>Réessayer</button>
        </div>
      } @else if (loaded()) {
        <div class="ph"><div class="hd"><h1 class="d28">Nous ne connaissons pas encore cette entreprise</h1>
          <p class="b13 c-sec">Elle n’a pas d’offre en ce moment. Cherchez-la par son nom.</p></div></div>
        <nr-company-look heading="Chercher cette entreprise" />
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class CompanyPageView {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  private readonly route = inject(ActivatedRoute);
  /** Its offers, and its file: one can exist without the other. */
  protected readonly page = signal<CompanyPage | null>(null);
  protected readonly file = signal<CompanyFile | null>(null);
  protected readonly loaded = signal(false);
  protected readonly error = signal('');
  protected readonly adding = signal('');
  protected readonly explaining = signal('');
  protected readonly busy = signal<'look' | 'write' | 'own' | null>(null);
  protected readonly title = signal('');
  protected readonly name = computed(() => this.page()?.name || this.file()?.name || '');
  protected readonly titles = computed(() => {
    const s = this.file()?.spontaneous;
    return s ? [...new Set([...(s.title ? [s.title] : []), ...s.titles])] : [];
  });
  /** « Loin de votre CV » is our reading: the person may still choose one of their jobs. */
  protected readonly canWrite = computed(() => {
    const f = this.file();
    return !!f && (f.spontaneous.possible || (f.spontaneous.reason === 'no_match' && (f.technologies.length > 0 || !!f.industry || !!f.about)));
  });
  protected readonly ANSWER = ANSWER;
  protected readonly NOTHING: Record<string, string> = {
    no_address: 'Son site ne publie pas d’adresse de recrutement.', no_site: 'Nous n’avons pas trouvé son site officiel.',
    unreachable: 'Son site ne répondait pas. Réessayez plus tard.',
  };
  protected readonly initials = initials;
  protected readonly plural = plural;
  protected readonly fmtDay = fmtDay;
  private slug = '';

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((m) => {
      this.slug = m.get('slug') ?? '';
      void this.load();
    });
  }

  protected async load(): Promise<void> {
    const slug = this.slug;
    this.page.set(null);
    this.file.set(null);
    this.loaded.set(false);
    this.error.set('');
    const path = encodeURIComponent(slug);
    const [page, file] = await Promise.all([
      this.known(this.api.get<CompanyPage>('/api/career/search/companies/' + path)),
      this.known(this.api.get<CompanyFile>('/api/career/companies/' + path)),
    ]);
    if (slug !== this.slug) return;
    this.page.set(page);
    if (file) this.take(file);
    if (page || file) this.error.set('');
    this.loaded.set(!this.error());
  }

  /** Null for a company this half knows nothing of. */
  private async known<T>(asked: Promise<T>): Promise<T | null> {
    try {
      return await asked;
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 404)) this.error.set(messageOf(e));
      return null;
    }
  }

  private take(f: CompanyFile): void {
    this.file.set(f);
    this.title.set(f.spontaneous.title ?? (f.spontaneous.titles.length === 1 ? f.spontaneous.titles[0] : ''));
  }

  protected stage(s: string): string {
    return STAGE_LABEL[s as Stage] ?? '';
  }

  protected look(): Promise<void> {
    return this.act('look', async () => {
      this.take(await this.api.post<CompanyFile>(`/api/career/companies/${encodeURIComponent(this.slug)}/look`));
      const f = this.file()!;
      const n = f.looked?.found ?? 0;
      if (f.looked?.added) {
        // The offers found on its own site are in Offres now: shown here at once
        this.page.set(await this.known(this.api.get<CompanyPage>('/api/career/search/companies/' + encodeURIComponent(this.slug))));
      }
      const offers = f.looked ? (n ? `${n} offre${n > 1 ? 's' : ''} trouvée${n > 1 ? 's' : ''} sur son site. ` : 'Aucune offre publiée sur son site. ') : '';
      this.toast.ok(offers + (f.contacts.length ? 'Son site est lu.' : 'Son site est lu : aucune adresse de recrutement publiée.'));
    });
  }

  /** email: an address the person found themself. */
  protected write(email?: string): Promise<void> {
    return this.act(email ? 'own' : 'write', async () => {
      await this.api.post(`/api/career/companies/${encodeURIComponent(this.slug)}/write`, { title: this.title() || null, email: email ?? null });
      this.toast.ok('La candidature est prête : relisez-la.');
      void this.router.navigate(['/app/candidatures/auto']);
    });
  }

  private async act(name: 'look' | 'write' | 'own', work: () => Promise<void>): Promise<void> {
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

  protected countries(c: CompanyPage): string {
    return c.countries.map((x) => COUNTRY_LABEL[x] ?? x).join(', ');
  }

  protected contracts(c: CompanyPage): string {
    return c.contracts.map((x) => CONTRACT_LABEL[x as Contract] ?? x).join(', ');
  }

  protected modes(c: CompanyPage): string {
    return c.modes.map((x) => MODE_LABEL[x] ?? x).join(', ');
  }

  protected async explain(j: Ranked): Promise<void> {
    this.explaining.set(j.id);
    try {
      const r = await this.api.post<Insight>(`/api/career/search/${j.id}/insight`, {});
      this.page.update((p) => p && { ...p, items: p.items.map((x) => (x.id === j.id ? { ...x, summary: r.summary, why: r.why, needsProfile: r.needsProfile } : x)) });
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.explaining.set('');
    }
  }

  protected async add(j: Ranked): Promise<void> {
    this.adding.set(j.id);
    try {
      const d = await this.api.post<Detail>('/api/career/applications', { jobId: j.id });
      void this.router.navigate(['/app/candidatures', d.id]);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.adding.set('');
    }
  }
}
