import { Component, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Board, LEVEL, LEVELS, PathCard, PathStatus, missing, shown } from './model';
import { ProfileQuestions } from './questions';

/** One job: how close the person is, why it suits them, what they have and what is missing. */
@Component({
  selector: 'nr-path-card',
  imports: [RouterLink, Icon],
  styles: `
    :host { display: block; min-width: 0; }
    .pc { height: 100%; gap: 10px; padding: 18px 20px; }
    .pc h3 { margin: 0; font: 600 16px/22px var(--font); overflow-wrap: anywhere; }
    .pc h3 a { color: var(--text-primary); text-decoration: none; }
    .pc h3 a:hover { text-decoration: underline; text-underline-offset: 3px; }
    .why { margin: 0; font: 400 13px/19px var(--font); color: var(--text-secondary); display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
    .sk { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
    .t { display: inline-flex; align-items: center; gap: 4px; min-height: 24px; padding: 2px 8px; border-radius: var(--r-sm); font: 500 12px/16px var(--font); overflow-wrap: anywhere; }
    .t.ok { background: var(--bg-success); color: var(--text-brand); }
    .t.no { border: 1px dashed var(--border-strong); color: var(--text-secondary); }
    .acts { display: flex; flex-wrap: wrap; gap: 8px; margin-top: auto; padding-top: 4px; }
    .sc { font: 600 20px/24px var(--font); white-space: nowrap; }
  `,
  template: `
    @let p = path();
    <article class="card pc">
      <div class="row between" style="align-items: flex-start">
        <span class="row wrap" style="gap: 6px"><span class="badge" [class]="'badge ' + level[p.fit.level].badge">{{ level[p.fit.level].label }}</span>
          @if (p.idea) { <span class="badge bd-o">Nouvelle idée</span> }</span>
        <span class="sc" [attr.aria-label]="p.fit.score + ' % de ce que demande ce métier'">{{ p.fit.score }}&nbsp;%</span>
      </div>
      <h3><a [routerLink]="['/app/metiers', p.id]">{{ p.title }}</a></h3>
      @if (p.why) { <p class="why" [attr.title]="p.why">{{ p.why }}</p> }
      @if (has().length || lacks().length) {
        <div class="sk">
          @for (n of has().slice(0, 4); track n.name) { <span class="t ok"><svg nrIcon="check" class="ic-12"></svg>{{ n.name }}</span> }
          @for (n of lacks().slice(0, 3); track n.name) { <span class="t no" title="Pas encore dans votre profil">{{ n.name }}</span> }
          @if (more() > 0) { <span class="c11 c-sec">+ {{ more() }}</span> }
        </div>
      }
      @if (p.progress && p.planned) {
        <span class="row c11 c-sec" style="gap: 10px"><span class="prog grow" role="progressbar" aria-label="Avancement du parcours" [attr.aria-valuenow]="p.progress.percent" aria-valuemin="0" aria-valuemax="100"><span [style.width.%]="p.progress.percent"></span></span>{{ p.progress.percent }}&nbsp;% du parcours</span>
      }
      <span class="c11 c-sec">{{ p.offers ? plural(p.offers, 'offre', 'offres') + ' ces 60 derniers jours' : 'Pas d’offre en ce moment' }}@if (p.weeks && lacks().length) { · environ {{ plural(p.weeks, 'semaine', 'semaines') }} de préparation }</span>
      <div class="acts">
        @if (p.status === 'chosen') {
          <a class="btn btn-primary btn-sm" [routerLink]="['/app/metiers', p.id]">{{ p.planned ? 'Continuer' : 'Créer mon parcours' }}<svg nrIcon="arrow-right"></svg></a>
          <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="status.emit('proposed')">Ne plus viser</button>
        } @else if (p.status === 'proposed') {
          <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="status.emit('chosen')">@if (busy()) { <span class="spin"></span> } @else { <svg nrIcon="plus"></svg> }Viser ce métier</button>
          <a class="btn btn-secondary btn-sm" [routerLink]="['/app/metiers', p.id]">Voir</a>
          <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="status.emit('hidden')">Masquer</button>
        } @else {
          <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="status.emit('proposed')"><svg nrIcon="undo"></svg>Remettre</button>
        }
      </div>
    </article>
  `,
})
export class PathCardView {
  readonly path = input.required<PathCard>();
  readonly busy = input(false);
  readonly status = output<PathStatus>();
  protected readonly level = LEVEL;
  protected readonly plural = plural;
  protected readonly has = computed(() => shown(this.path().fit));
  protected readonly lacks = computed(() => missing(this.path().fit));
  protected readonly more = computed(() => Math.max(0, this.has().length - 4) + Math.max(0, this.lacks().length - 3));
}

/**
 * « Mes métiers »: the jobs a person can aim at with their own path, with or without an offer today. The ones they aim at
 * also feed the offers and « Candidatures automatiques ».
 */
@Component({
  selector: 'nr-paths',
  imports: [FormsModule, RouterLink, Icon, PathCardView, ProfileQuestions],
  styles: `
    .cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(300px, 100%), 1fr)); gap: 16px; }
    .grp { display: flex; flex-direction: column; gap: 12px; }
    .grp > header { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 12px; }
    .add { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; }
    .hid summary { cursor: pointer; width: fit-content; }
    @media (max-width: 560px) { .add { grid-template-columns: 1fr; } }
  `,
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Mes métiers</h1>
          <p class="b13 c-sec" style="max-width: 680px">Les métiers que vous pouvez viser avec votre parcours, même quand personne ne recrute aujourd’hui. Ceux que vous visez servent aussi à vos offres et à vos candidatures automatiques.</p></div>
        @if (board()?.analysedAt) {
          <button class="btn btn-secondary" type="button" [disabled]="!!busy()" (click)="analyse()">
            @if (busy() === 'analyse') { <span class="spin"></span>Recherche… } @else { <svg nrIcon="refresh"></svg>Chercher d’autres métiers }</button>
        }
      </div>

      @if (board(); as b) {
        @if (busy() === 'analyse') {
          <p class="callout brand" role="status"><span class="spin"></span><span>L’IA lit votre CV et votre profil, puis cherche vos métiers. Cela prend environ une minute.</span></p>
        } @else if (b.stale && b.analysedAt) {
          <p class="callout" role="note"><svg nrIcon="info"></svg><span class="grow">Votre profil a changé depuis le {{ fmtDay(b.analysedAt) }}. Les pourcentages sont à jour ; cherchez d’autres métiers pour avoir de nouvelles idées.</span></p>
        }

        @if (b.empty) {
          <div class="empty"><b>Commençons par votre parcours</b><span>Importez votre CV ou répondez à quelques questions. Vos métiers viennent de là.</span>
            <a class="btn btn-primary" routerLink="/app/premiers-pas">Commencer</a></div>
        } @else if (!b.paths.length) {
          <div class="empty"><b>Quels métiers pouvez-vous viser ?</b>
            <span style="max-width: 520px">L’IA lit votre CV et propose des métiers proches du vôtre, et d’autres auxquels vous n’avez pas pensé. Pour chacun : ce que vous avez déjà, ce qui manque et comment l’apprendre.</span>
            <button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="analyse()">
              @if (busy() === 'analyse') { <span class="spin"></span>Recherche… } @else { <svg nrIcon="sparkle"></svg>Trouver mes métiers }</button></div>
        }

        @if (!b.empty) {
          <div class="cols">
            <div class="mc" style="gap: 28px">
              @if (chosen().length) {
                <section class="grp" aria-labelledby="h-chosen">
                  <header><h2 class="h18" id="h-chosen">Métiers visés</h2></header>
                  <div class="cards">
                    @for (p of chosen(); track p.id) { <nr-path-card [path]="p" [busy]="busy() === p.id" (status)="set(p, $event)" /> }
                  </div>
                </section>
              }
              @for (g of groups(); track g.level.v) {
                <section class="grp" [attr.aria-labelledby]="'h-' + g.level.v">
                  <header><h2 class="h18" [id]="'h-' + g.level.v">{{ g.level.label }}</h2><span class="b13 c-sec">{{ g.level.text }}</span></header>
                  <div class="cards">
                    @for (p of g.paths; track p.id) { <nr-path-card [path]="p" [busy]="busy() === p.id" (status)="set(p, $event)" /> }
                  </div>
                </section>
              }
              @if (hidden().length) {
                <details class="hid"><summary class="b13 c-sec">Métiers masqués ({{ hidden().length }})</summary>
                  <div class="cards" style="margin-top: 12px">
                    @for (p of hidden(); track p.id) { <nr-path-card [path]="p" [busy]="busy() === p.id" (status)="set(p, $event)" /> }
                  </div></details>
              }
            </div>

            <aside class="sc">
              <nr-profile-questions [questions]="b.questions" (changed)="reload()" />
              <section class="card" aria-labelledby="h-add">
                <h2 class="h16" id="h-add">Un autre métier en tête ?</h2>
                <form class="add" (ngSubmit)="add()">
                  <label class="input"><span class="sr-only">Nom du métier</span><input type="text" name="title" [(ngModel)]="typed" maxlength="80" placeholder="Ingénieur DevOps" /></label>
                  <button class="btn btn-secondary" type="submit" [disabled]="!!busy() || typed.trim().length < 3">@if (busy() === 'add') { <span class="spin"></span>Analyse… } @else { Ajouter }</button>
                </form>
                <span class="hint">Nous comparons votre profil à ce que demande ce métier.</span>
              </section>
              @if (chosen().length) {
                <section class="card" aria-labelledby="h-auto">
                  <h2 class="h16" id="h-auto">Et les offres ?</h2>
                  <p class="b13 c-sec" style="margin: 0">nextrole cherche chaque jour des offres pour vos métiers visés et prépare vos candidatures.</p>
                  <a class="btn btn-secondary btn-sm" style="align-self: flex-start" routerLink="/app/candidatures/auto">Candidatures automatiques<svg nrIcon="arrow-right"></svg></a>
                </section>
              }
            </aside>
          </div>
        }
      } @else if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="reload()">Réessayer</button></div>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class PathsBoard {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  protected readonly board = signal<Board | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal<string | null>(null);
  protected readonly fmtDay = fmtDay;
  protected typed = '';

  private readonly of = (status: PathStatus) => (this.board()?.paths ?? []).filter((p) => p.status === status);
  protected readonly chosen = computed(() => this.of('chosen'));
  protected readonly hidden = computed(() => this.of('hidden'));
  protected readonly groups = computed(() => {
    const proposed = this.of('proposed');
    return LEVELS.map((level) => ({ level, paths: proposed.filter((p) => p.fit.level === level.v) })).filter((g) => g.paths.length);
  });

  constructor() {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    try {
      this.board.set(await this.api.get<Board>('/api/career/paths'));
      this.error.set('');
    } catch (e) {
      if (this.board()) this.toast.error(messageOf(e));
      else this.error.set(messageOf(e));
    }
  }

  protected analyse(): Promise<void> {
    return this.act('analyse', async () => {
      const before = new Set((this.board()?.paths ?? []).map((p) => p.title));
      const board = await this.api.post<Board>('/api/career/paths/analyse');
      this.board.set(board);
      const fresh = board.paths.filter((p) => !before.has(p.title)).length;
      this.toast.ok(fresh ? `${plural(fresh, 'métier trouvé', 'métiers trouvés')}.` : 'Votre liste est à jour.');
    });
  }

  protected set(p: PathCard, status: PathStatus): Promise<void> {
    return this.act(p.id, async () => {
      const saved = await this.api.patch<PathCard>(`/api/career/paths/${p.id}`, { status });
      this.board.update((b) => b && { ...b, paths: b.paths.map((x) => (x.id === saved.id ? saved : x)) });
      if (status === 'chosen') this.toast.ok('Métier visé. Vos offres en tiennent compte.');
    });
  }

  protected add(): Promise<void> {
    return this.act('add', async () => {
      const p = await this.api.post<PathCard>('/api/career/paths', { title: this.typed.trim() });
      this.typed = '';
      await this.router.navigate(['/app/metiers', p.id]);
    });
  }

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
}
