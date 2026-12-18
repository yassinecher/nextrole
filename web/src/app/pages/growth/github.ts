import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { GrowthHead } from './growth';
import { GithubAccount, GithubAttached, GithubDeep, GithubRepo, GithubReview, GithubView, PRIORITY_LABEL } from './model';

interface Edit { title: string; text: string; dates: string; tools: string[] }
/** What the person keeps of a deep read: the ticked lines and the experience they go into. */
interface Pick { entryId: string; lines: string[] }

/** « Mes projets GitHub »: choose a repository, accept its project entry, have it reviewed. */
@Component({
  selector: 'nr-growth-github',
  imports: [FormsModule, RouterLink, Icon, GrowthHead],
  styles: `
    .repo { gap: 10px }
    .box { border: 1px solid var(--border-default); border-radius: var(--r-md); padding: 14px; display: flex; flex-direction: column; gap: 8px }
    .box label { display: flex; flex-direction: column; gap: 4px }
    .tools { display: flex; gap: 10px; flex-wrap: wrap }
    .tools label { flex-direction: row; align-items: center }
    textarea { height: auto; min-height: 64px; padding: 10px; font: inherit }
    ul { margin: 0; padding-inline-start: 18px; display: flex; flex-direction: column; gap: 4px }
    .line { display: flex; flex-direction: row !important; align-items: flex-start; gap: 8px }
    .line input { margin-top: 3px }
    select.input { height: 36px }
  `,
  template: `
    <main class="main">
      <nr-growth-head />
      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (!account()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!account()!.linked || changing()) {
        <form class="card" style="max-width: 560px; gap: 14px" (ngSubmit)="declare()">
          <h2 class="h16">Quel est votre compte GitHub ?</h2>
          <p class="b13 c-sec">nextrole lit seulement vos dépôts publics. Rien n’entre dans votre profil ou votre CV sans votre accord.</p>
          <label class="field"><span class="lbl">Nom ou adresse du compte</span>
            <span class="input"><input name="login" [(ngModel)]="login" maxlength="200" placeholder="github.com/votre-nom" autocomplete="off" autocapitalize="none" spellcheck="false"></span></label>
          <div class="row wrap">
            <button class="btn btn-primary" type="submit" [disabled]="!!busy() || !login.trim()">
              @if (busy() === 'account') { <span class="spin"></span> } Voir mes projets</button>
            @if (changing()) { <button class="btn btn-ghost" type="button" (click)="changing.set(false)">Annuler</button> }
            @else if (canLink()) { <a class="btn btn-ghost" href="/api/account/oauth/github/start"><svg nrIcon="link"></svg>Se connecter avec GitHub</a> }
          </div>
        </form>
      } @else if (!repos().length) {
        <div class="empty"><b>Aucun projet public</b>
          <span>Le compte {{ account()!.login }} n’a pas encore de dépôt public à lui.</span>
          @if (account()!.declared) { <button class="btn btn-secondary" type="button" (click)="changing.set(true)">Changer de compte</button> }</div>
      } @else {
        <p class="b13 c-sec">Dépôts publics de <a [href]="account()!.url" target="_blank" rel="noopener">{{ account()!.login }}</a>.
          Rien n’entre dans votre profil ou votre CV sans votre accord.
          @if (account()!.declared) { <button class="btn btn-ghost btn-sm" type="button" (click)="changing.set(true)">Changer de compte</button> }</p>
        @for (r of repos(); track r.id) {
          <section class="card repo">
            <div class="row between wrap">
              <div>
                <h2 class="h16"><a [href]="r.url" target="_blank" rel="noopener">{{ r.name }}</a></h2>
                <p class="b13 c-sec">{{ r.description || 'Pas de description' }}</p>
                <span class="c11 c-sec">{{ r.language ? r.language + ' · ' : '' }}modifié le {{ fmtDay(r.pushedAt) }}</span>
              </div>
              <div class="row wrap">
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="open(r)">
                  @if (busy() === r.name + ':read') { <span class="spin"></span>Lecture… } @else { <svg nrIcon="plus"></svg>{{ r.proposalStatus === 'added' ? 'Voir' : 'Importer' }} }</button>
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="deep(r)">
                  @if (busy() === r.name + ':deep') { <span class="spin"></span>Lecture du code… } @else { <svg nrIcon="search"></svg>Lire le code }</button>
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="review(r)">
                  @if (busy() === r.name + ':review') { <span class="spin"></span>Revue… } @else { <svg nrIcon="sparkle"></svg>Faire la revue }</button>
              </div>
            </div>

            @if (busy() === r.name + ':deep') {
              <p class="c11 c-sec" role="status">nextrole lit les fichiers de code du dépôt. Cela peut prendre une minute.</p>
            }
            @if (deeps()[r.name]; as d) {
              <div class="box">
                <b class="b13">Ce que le code montre</b>
                <span class="c11 c-sec">{{ d.proof.title }}. Chaque ligne vient d’un fichier du dépôt. Cochez ce que vous voulez dans votre CV.</span>
                @if (d.proof.note) { <p class="callout warn" role="status">{{ d.proof.note }}</p> }
                @if (d.proof.contributors > 1) {
                  <p class="callout warn" role="status">Projet en équipe ({{ d.proof.contributors }} personnes) : cochez seulement ce que vous avez fait vous-même.</p>
                }
                @for (l of d.proof.bullets; track l.text) {
                  <label class="line b13"><input type="checkbox" [checked]="picked(r, l.text)" (change)="flip(r, l.text)" />
                    <span>{{ l.text }} <span class="c11 c-sec">({{ l.file }})</span></span></label>
                }
                @if (d.proof.features.length) {
                  <b class="c11">Autres choses que le code montre</b>
                  @for (l of d.proof.features; track l.text) {
                    <label class="line b13"><input type="checkbox" [checked]="picked(r, l.text)" (change)="flip(r, l.text)" />
                      <span>{{ l.text }} <span class="c11 c-sec">({{ l.file }})</span></span></label>
                  }
                }
                @if (!d.proof.bullets.length && !d.proof.features.length) {
                  <p class="b13 c-sec">Le code lu ne montre pas encore de ligne sûre pour un CV.</p>
                } @else if (!d.homes.length) {
                  <p class="b13 c-sec">Ajoutez d’abord ce projet ou l’expérience où vous l’avez fait à votre profil (bouton « Importer »).</p>
                } @else {
                  <label class="c11">C’est le code de :
                    <select class="input" [(ngModel)]="pick(r, d).entryId">
                      @for (h of d.homes; track h.id) { <option [value]="h.id">{{ h.title }}{{ h.org ? ' · ' + h.org : '' }}</option> }
                    </select></label>
                  <div class="row">
                    <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || !pick(r, d).lines.length" (click)="attach(r, d)">
                      @if (busy() === r.name + ':attach') { <span class="spin"></span> } Ajouter à cette expérience</button>
                    <span class="c11 c-sec">{{ pick(r, d).lines.length }} {{ pick(r, d).lines.length > 1 ? 'lignes cochées' : 'ligne cochée' }}</span>
                  </div>
                }
              </div>
            }

            @if (views()[r.name]; as v) {
              @if (v.proposalStatus === 'offered') {
                <div class="box">
                  <b class="b13">Ajouter ce projet à votre profil ?</b>
                  <span class="c11 c-sec">Tout vient du dépôt. Corrigez si besoin.</span>
                  <label class="c11">Nom <input class="input" [(ngModel)]="edit(v).title" /></label>
                  <label class="c11">Description <textarea class="input" rows="2" [(ngModel)]="edit(v).text"></textarea></label>
                  <label class="c11">Dates <input class="input" [(ngModel)]="edit(v).dates" /></label>
                  @if (v.proposal.tools.length) {
                    <div class="tools c11">Technologies :
                      @for (t of v.proposal.tools; track t) {
                        <label><input type="checkbox" [checked]="edit(v).tools.includes(t)" (change)="toggle(v, t)" /> {{ t }}</label>
                      }
                    </div>
                  }
                  <div class="row">
                    <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || !edit(v).title.trim()" (click)="answer(r, v, true)">Ajouter à mon profil</button>
                    <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="answer(r, v, false)">Non merci</button>
                  </div>
                </div>
              } @else if (v.proposalStatus === 'added') {
                <div class="row wrap">
                  <span class="c11 c-sec"><svg nrIcon="check" class="ic-12"></svg> Dans votre profil</span>
                  @if (v.inCv) { <span class="c11 c-sec"><svg nrIcon="check" class="ic-12"></svg> Dans votre CV principal</span> } @else {
                    <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy()" (click)="toCv(r)">Ajouter à mon CV principal</button>
                  }
                </div>
              } @else { <span class="c11 c-sec">Vous n’avez pas voulu ajouter ce projet.</span> }

              @if (v.review; as w) {
                <div class="box">
                  <b class="b14">Revue du {{ fmtDay(v.reviewedAt!) }}</b>
                  @if (w.aiNote) { <p class="callout warn" role="status">{{ w.aiNote }}</p> }
                  @if (w.ai) {
                    @if (w.ai.recruiter) { <p class="b13"><b>Ce que voit un recruteur :</b> {{ w.ai.recruiter }}</p> }
                    @if (w.ai.strengths.length) { <b class="b13">Points forts</b>
                      <ul class="b13">@for (s of w.ai.strengths; track s) { <li>{{ s }}</li> }</ul> }
                  }
                  @if (w.fixes.length) { <b class="b13">À corriger</b>
                    <ul class="b13">@for (f of w.fixes; track f.text) { <li>{{ f.text }} <span class="c11 c-sec">({{ PRIORITY[f.priority] }})</span></li> }</ul> }
                  <details class="b13"><summary>Contrôles réussis : {{ passed(w) }} sur {{ w.checks.length }}</summary>
                    <ul>@for (c of w.checks; track c.id) { <li>{{ c.label }} : {{ c.ok ? 'oui' : 'à corriger' }}</li> }</ul></details>
                  @if (w.ai?.cvAfter) { <p class="b13"><b>Dans le CV, après les corrections :</b> {{ w.ai!.cvAfter }}</p> }
                  @if (w.gaps.length) { <p class="b13"><b>Demandé par les offres, montré par ce projet :</b>
                    @for (g of w.gaps; track g.skill) { {{ g.skill }} ({{ g.offers }} offres){{ $last ? '' : ', ' }} }
                    <a routerLink="/app/progresser/manques">Voir mes manques</a></p> }
                  @if (w.roadmap.length) { <p class="b13"><b>Lié à votre feuille de route :</b> {{ w.roadmap.join(', ') }}.
                    <a routerLink="/app/progresser/feuille-de-route">Ouvrir</a></p> }
                </div>
              }
            }
          </section>
        }
      }
    </main>
  `,
})
export class GrowthGithub {
  private readonly api = inject(Api);
  private readonly toaster = inject(Toaster);
  protected readonly fmtDay = fmtDay;
  protected readonly PRIORITY = PRIORITY_LABEL;
  protected readonly account = signal<GithubAccount | null>(null);
  /** Without its keys in .env, GitHub is not among the sign-in providers: no button that leads to an error. */
  protected readonly canLink = signal(false);
  protected readonly changing = signal(false);
  protected login = '';
  protected readonly repos = signal<GithubRepo[]>([]);
  protected readonly views = signal<Record<string, GithubView>>({});
  protected readonly error = signal('');
  protected readonly busy = signal<string | null>(null);
  private readonly edits = new Map<string, Edit>();
  protected readonly deeps = signal<Record<string, GithubDeep>>({});
  private readonly picks = new Map<string, Pick>();

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.error.set('');
    this.account.set(null);
    try {
      const account = await this.api.get<GithubAccount>('/api/career/github/account');
      if (account.linked) {
        const [repos, views] = await Promise.all([
          this.api.get<GithubRepo[]>('/api/career/github/repos'),
          this.api.get<GithubView[]>('/api/career/github/imported'),
        ]);
        this.repos.set(repos);
        this.views.set(Object.fromEntries(views.map((v) => [v.snapshot.name, v])));
      } else {
        const on = await this.api.get<{ id: string }[]>('/api/account/oauth/providers').catch(() => []);
        this.canLink.set(on.some((x) => x.id === 'github'));
      }
      this.account.set(account);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async declare(): Promise<void> {
    this.busy.set('account');
    try {
      await this.api.put<GithubAccount>('/api/career/github/account', { login: this.login.trim() });
      this.changing.set(false);
      await this.load();
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected edit(v: GithubView): Edit {
    let e = this.edits.get(v.snapshot.name);
    if (!e) {
      e = { title: v.proposal.title, text: v.proposal.text, dates: v.proposal.dates, tools: [...v.proposal.tools] };
      this.edits.set(v.snapshot.name, e);
    }
    return e;
  }

  protected toggle(v: GithubView, tool: string): void {
    const e = this.edit(v);
    e.tools = e.tools.includes(tool) ? e.tools.filter((t) => t !== tool) : [...e.tools, tool];
  }

  /** The lines for a CV are ticked at first, the other findings are not; the likeliest experience is chosen. */
  protected pick(r: GithubRepo, d: GithubDeep): Pick {
    let p = this.picks.get(r.name);
    if (!p) {
      p = { entryId: (d.homes.find((h) => h.best) ?? d.homes[0])?.id ?? '', lines: d.proof.bullets.map((b) => b.text) };
      this.picks.set(r.name, p);
    }
    return p;
  }

  protected picked(r: GithubRepo, line: string): boolean {
    return this.picks.get(r.name)?.lines.includes(line) ?? false;
  }

  protected flip(r: GithubRepo, line: string): void {
    const d = this.deeps()[r.name];
    if (!d) {
      return;
    }
    const p = this.pick(r, d);
    p.lines = p.lines.includes(line) ? p.lines.filter((l) => l !== line) : [...p.lines, line];
  }

  protected async deep(r: GithubRepo): Promise<void> {
    this.busy.set(`${r.name}:deep`);
    try {
      const d = await this.api.post<GithubDeep>(this.url(r, 'deep'));
      this.picks.delete(r.name);
      this.deeps.update((all) => ({ ...all, [r.name]: d }));
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected async attach(r: GithubRepo, d: GithubDeep): Promise<void> {
    const p = this.pick(r, d);
    this.busy.set(`${r.name}:attach`);
    try {
      const done = await this.api.post<GithubAttached>(this.url(r, 'attach'), { entryId: p.entryId, lines: p.lines });
      this.toaster.ok(done.added === 0 ? `Ces lignes étaient déjà dans « ${done.title} ».`
        : `${done.added > 1 ? done.added + ' lignes ajoutées' : 'Une ligne ajoutée'} à « ${done.title} »` + (done.inCv ? ' et à votre CV principal.' : '.'));
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected passed(w: GithubReview): number {
    return w.checks.filter((c) => c.ok).length;
  }

  protected open(r: GithubRepo): Promise<void> {
    return this.run(r, 'read', () => this.api.post<GithubView>(this.url(r, 'read')));
  }

  protected review(r: GithubRepo): Promise<void> {
    return this.run(r, 'review', async () => {
      await this.api.post<GithubReview>(this.url(r, 'review'));
      return this.api.get<GithubView>(this.url(r));
    });
  }

  protected answer(r: GithubRepo, v: GithubView, accept: boolean): Promise<void> {
    return this.run(r, 'profile', async () => {
      const view = await this.api.post<GithubView>(this.url(r, 'profile'), accept ? { accept, ...this.edit(v) } : { accept });
      if (accept) {
        this.toaster.ok('Ajouté à votre profil.');
      }
      return view;
    });
  }

  protected toCv(r: GithubRepo): Promise<void> {
    return this.run(r, 'cv', async () => {
      const view = await this.api.post<GithubView>(this.url(r, 'cv'));
      this.toaster.ok('Ajouté à votre CV principal.');
      return view;
    });
  }

  private url(r: GithubRepo, action = ''): string {
    return `/api/career/github/repos/${encodeURIComponent(r.name)}${action ? '/' + action : ''}`;
  }

  private async run(r: GithubRepo, action: string, call: () => Promise<GithubView>): Promise<void> {
    this.busy.set(`${r.name}:${action}`);
    try {
      const view = await call();
      this.views.update((all) => ({ ...all, [r.name]: view }));
      this.repos.update((all) => all.map((x) => (x.id === r.id ? { ...x, proposalStatus: view.proposalStatus } : x)));
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }
}
