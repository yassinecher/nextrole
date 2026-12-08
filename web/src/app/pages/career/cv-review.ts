import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CvChat } from './cv-chat';
import { CvView } from './model';

type Priority = 'high' | 'medium' | 'low';
interface Score { value: number; by: 'ai' | 'code' }
interface Weakness { id: string; area: string; topic: string; priority: Priority; text: string; why: string; by: 'ai' | 'code' }
interface Check { id: string; area: string; label: string; ok: boolean }
interface Correction {
  id: string; path: string; where: string; kind: string; max: number;
  original: string; suggestion: string; reason: string; priority: Priority;
}
type Action = 'accept' | 'reject' | 'edit';
interface Decision { action: Action; text?: string }

/** A review of one CV (lot CV-4), as /api/career/cvs/{id}/review returns it. */
export interface CvReview {
  id: string; cvId: string; cvVersion: number; current: boolean; cached: boolean; createdAt: string; appliedAt: string | null;
  lang: 'fr' | 'en'; targetRole: string | null; hasJob: boolean; jobExcerpt: string | null; estimate: string; words: number;
  scores: { content: Score; presentation: Score; ats: Score; relevance: Score | null };
  strengths: string[]; weaknesses: Weakness[]; checks: Check[]; corrections: Correction[]; refused: number;
  decisions: Record<string, Decision>; aiError?: string;
}
interface Applied { cv: CvView; applied: number; rejected: number; before: string | null }

const PRIORITY: Record<Priority, { label: string; badge: string }> = {
  high: { label: 'Important', badge: 'bd-d' },
  medium: { label: 'Moyen', badge: 'bd-w' },
  low: { label: 'Mineur', badge: 'bd-n' },
};

/**
 * « Revue » of one CV (lot CV-4): scores shown as estimates, the weaknesses ranked with why they
 * matter, the code's checks, and the corrections to accept, refuse or edit. Applying makes one new
 * version of the CV: the version before stays in the history and can come back.
 */
@Component({
  selector: 'nr-cv-review',
  imports: [FormsModule, RouterLink, Icon, CvChat],
  styles: `
    .scores { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px }
    .sc { display: flex; flex-direction: column; gap: 2px; padding: 12px; border: 1px solid var(--border-strong, #d5ddd8); border-radius: 10px; background: #fff }
    .sc b { font: 600 24px/30px var(--font) }
    .list { display: flex; flex-direction: column; gap: 10px; margin: 0; padding: 0; list-style: none }
    .wk { display: grid; grid-template-columns: auto 1fr; gap: 4px 10px; align-items: start }
    .chk { display: flex; gap: 8px; align-items: center }
    .ok { color: #2f7053 } .ko { color: var(--text-danger, #b42318) }
    .cor { gap: 10px }
    .cor.is-reject { opacity: .65 }
    .side { display: grid; grid-template-columns: 1fr 1fr; gap: 10px }
    .side > div { display: flex; flex-direction: column; gap: 4px; padding: 10px; border-radius: 8px; background: var(--bg-subtle, #f5f7f6) }
    .side > div.new { background: var(--bg-brand-soft, #eaf4ef) }
    .acts { display: flex; flex-wrap: wrap; gap: 6px; align-items: center }
    .bar { position: sticky; bottom: 0; display: flex; flex-wrap: wrap; gap: 8px; align-items: center; justify-content: space-between;
      padding: 12px 0; background: var(--bg-page, #fbfcfb); border-top: 1px solid #e2e8e3 }
    @media (max-width: 760px) { .scores { grid-template-columns: repeat(2, minmax(0, 1fr)) } .side { grid-template-columns: 1fr } }
  `,
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Revue du CV</h1>
          <p class="b13 c-sec" style="max-width: 680px">{{ cv()?.name || 'Votre CV' }} : ce qui marche, ce qui manque, et des corrections à valider une par une.
            Rien ne change sans votre accord.</p>
        </div>
        <span class="row">
          <a class="btn btn-ghost btn-sm" [routerLink]="['/app/cv', cvId]"><svg nrIcon="arrow-left"></svg>Retour au CV</a>
          <a class="c11s" routerLink="/app/mes-cv" style="color: #2f7053">Mes CV</a>
        </span>
      </div>

      @if (loadError()) {
        <div class="callout danger" role="alert"><span class="grow">{{ loadError() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (!cv()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <section class="card" aria-labelledby="h-ask">
          <div class="card-h"><h2 class="h16" id="h-ask">Revoir ce CV</h2></div>
          <div class="grid2">
            <label class="field"><span class="lbl">Poste visé</span>
              <span class="input"><input [(ngModel)]="role" maxlength="120" placeholder="Ex. : Développeur Java"></span></label>
            <label class="field"><span class="lbl">Langue du CV à relire</span>
              <span class="sel"><select [(ngModel)]="lang"><option value="fr">Français</option><option value="en">English</option></select><svg nrIcon="chevron-down"></svg></span></label>
          </div>
          <label class="field"><span class="lbl">Offre d’emploi (facultatif)</span>
            <span class="input area"><textarea rows="4" [(ngModel)]="job" maxlength="20000" placeholder="Collez le texte de l’offre pour voir si le CV y répond."></textarea></span>
            <span class="hint">L’offre sert à juger le CV. Une compétence demandée par l’offre n’entre jamais dans votre CV à votre place.</span></label>
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-primary" type="button" [disabled]="running()" (click)="run()">
              <svg nrIcon="sparkle"></svg>{{ review() ? 'Relancer la revue' : 'Lancer la revue' }}</button>
          </div>
        </section>

        @if (runError()) {
          <div class="callout danger" role="alert"><span class="grow">{{ runError() }}</span>
            <button class="btn btn-secondary btn-sm" type="button" (click)="run()">Réessayer</button></div>
        }
        @if (running()) {
          <div class="loading"><span class="spin"></span>L’IA relit votre CV. Cela peut prendre une minute.</div>
        } @else if (review() === null) {
          <div class="empty"><b>Pas encore de revue</b>
            <span>Lancez la revue : le contenu, la présentation et la lecture par les logiciels de recrutement sont vérifiés.</span></div>
        } @else if (review(); as r) {
          @if (!r.current) {
            <div class="callout warn"><svg nrIcon="info"></svg><span>Le CV a changé depuis cette revue. Relancez-la pour avoir des corrections à jour.</span></div>
          }
          @if (r.aiError) { <div class="callout warn"><svg nrIcon="info"></svg><span>{{ r.aiError }}</span></div> }
          @if (done(); as d) {
            <div class="callout brand" role="status"><svg nrIcon="check"></svg>
              <span class="grow">{{ plural(d.applied, 'correction appliquée', 'corrections appliquées') }} : une nouvelle version du CV est créée. L’ancienne reste dans l’historique.</span>
              @if (d.before) { <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="undo(d.before)"><svg nrIcon="undo"></svg>Revenir à la version d’avant</button> }
              <a class="btn btn-primary btn-sm" [routerLink]="['/app/cv', cvId]">Voir le CV</a>
            </div>
          }

          <section class="card" aria-labelledby="h-scores">
            <div class="card-h"><h2 class="h16" id="h-scores">Estimation</h2>
              <span class="c11 c-sec">Revue du {{ day(r.createdAt) }}@if (r.targetRole) { · poste visé : {{ r.targetRole }} }@if (r.hasJob) { · avec l’offre collée }</span></div>
            <div class="scores">
              @for (s of scoreList(); track s.key) {
                <div class="sc"><span class="c11 c-sec">{{ s.label }}</span>
                  @if (s.score) { <b>{{ s.score.value }}<span class="c11 c-sec">/100</span></b><span class="c11 c-sec">estimation · {{ s.score.by === 'ai' ? 'avis de l’IA' : 'contrôles automatiques' }}</span> }
                  @else { <b>—</b><span class="c11 c-sec">Indiquez un poste ou une offre</span> }
                </div>
              }
            </div>
            <p class="c11 c-sec" style="margin: 0"><svg nrIcon="info" class="ic-12"></svg> {{ r.estimate }}</p>
          </section>

          <div class="grid2" style="align-items: start; gap: 16px">
            <section class="card" aria-labelledby="h-weak">
              <div class="card-h"><h2 class="h16" id="h-weak">À améliorer</h2><span class="c11 c-sec">Du plus important au moins important</span></div>
              @if (!r.weaknesses.length) { <p class="b13 c-sec">Rien d’important à signaler.</p> }
              <ul class="list">
                @for (w of r.weaknesses; track w.id) {
                  <li class="wk"><span class="badge" [class]="'badge ' + prio(w.priority).badge">{{ prio(w.priority).label }}</span>
                    <span><b class="t13">{{ w.text }}</b><br><span class="p12 c-sec">Pourquoi : {{ w.why }}</span></span></li>
                }
              </ul>
            </section>
            <div style="display: flex; flex-direction: column; gap: 16px">
              @if (r.strengths.length) {
                <section class="card" aria-labelledby="h-strong">
                  <div class="card-h"><h2 class="h16" id="h-strong">Points forts</h2></div>
                  <ul class="list">@for (s of r.strengths; track $index) { <li class="chk"><svg nrIcon="check" class="ic-16 ok"></svg><span class="b13">{{ s }}</span></li> }</ul>
                </section>
              }
              <section class="card" aria-labelledby="h-checks">
                <div class="card-h"><h2 class="h16" id="h-checks">Contrôles automatiques</h2><span class="c11 c-sec">{{ r.words }} mots</span></div>
                <ul class="list">
                  @for (c of r.checks; track c.id) {
                    <li class="chk"><svg [nrIcon]="c.ok ? 'check' : 'x'" class="ic-16" [class.ok]="c.ok" [class.ko]="!c.ok"></svg>
                      <span class="b13">{{ c.label }}</span><span class="sr-only">{{ c.ok ? 'bon' : 'à revoir' }}</span></li>
                  }
                </ul>
              </section>
            </div>
          </div>

          <section aria-labelledby="h-fix" style="display: flex; flex-direction: column; gap: 12px">
            <div class="row between wrap"><h2 class="h16" id="h-fix">Corrections proposées</h2>
              <span class="c11 c-sec">Le texte change en {{ r.lang === 'en' ? 'anglais' : 'français' }} ; l’autre langue sera à retraduire depuis le CV.</span></div>
            @if (r.refused) {
              <div class="callout"><svg nrIcon="shield"></svg>
                <span>{{ plural(r.refused, 'proposition écartée', 'propositions écartées') }} : elles ajoutaient un fait absent de votre CV et de votre profil (chiffre, date, outil, entreprise).</span></div>
            }
            @if (!r.corrections.length) {
              <div class="empty"><b>Aucune correction</b><span>{{ r.aiError ? 'L’IA n’a pas pu relire le texte cette fois.' : 'Le texte de ce CV n’a pas besoin de correction.' }}</span></div>
            }
            @for (c of r.corrections; track c.id) {
              @let d = decisions()[c.id];
              <article class="card cor" [class.is-reject]="d?.action === 'reject'">
                <div class="row between wrap">
                  <span class="row"><span [class]="'badge ' + prio(c.priority).badge">{{ prio(c.priority).label }}</span><b class="t13">{{ c.where }}</b></span>
                  @if (d) { <span class="badge" [class]="'badge ' + (d.action === 'reject' ? 'bd-n' : 'bd-s')">{{ d.action === 'reject' ? 'Refusée' : d.action === 'edit' ? 'Modifiée' : 'Acceptée' }}</span> }
                </div>
                <div class="side">
                  <div><span class="c11 c-sec">Avant</span><span class="b13">{{ c.original }}</span></div>
                  <div class="new"><span class="c11 c-sec">Proposé</span>
                    @if (editing() === c.id) {
                      <span class="input area"><textarea rows="3" [(ngModel)]="draft" [maxlength]="c.max" aria-label="Votre version"></textarea></span>
                    } @else {
                      <span class="b13">{{ d?.action === 'edit' ? d!.text : c.suggestion }}</span>
                    }
                  </div>
                </div>
                @if (c.reason) { <p class="p12 c-sec" style="margin: 0">Pourquoi : {{ c.reason }}</p> }
                @if (r.current && !r.appliedAt) {
                  <div class="acts">
                    @if (editing() === c.id) {
                      <button class="btn btn-primary btn-sm" type="button" [disabled]="!draft.trim()" (click)="decide(c, 'edit')">Garder ma version</button>
                      <button class="btn btn-ghost btn-sm" type="button" (click)="editing.set(null)">Annuler</button>
                    } @else {
                      <button class="btn btn-sm" type="button" [class]="'btn btn-sm ' + (d?.action === 'accept' ? 'btn-primary' : 'btn-secondary')" (click)="decide(c, 'accept')"><svg nrIcon="check"></svg>Accepter</button>
                      <button class="btn btn-secondary btn-sm" type="button" (click)="decide(c, 'reject')"><svg nrIcon="x"></svg>Refuser</button>
                      <button class="btn btn-ghost btn-sm" type="button" (click)="startEdit(c)"><svg nrIcon="edit"></svg>Modifier</button>
                    }
                  </div>
                }
              </article>
            }
            @if (r.corrections.length && r.current && !r.appliedAt) {
              <div class="bar">
                <span class="b13 c-sec">{{ plural(chosen(), 'correction choisie', 'corrections choisies') }}</span>
                <span class="row">
                  <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="acceptAll()">Tout accepter</button>
                  <button class="btn btn-primary" type="button" [disabled]="busy() || !decided()" (click)="apply()">
                    @if (busy()) { <span class="spin"></span> }Appliquer au CV</button>
                </span>
              </div>
            }
          </section>
        }
        <nr-cv-chat [cvId]="cvId" [version]="cv()!.version" [lang]="lang" (applied)="chatApplied($event)" />
      }
    </main>
  `,
})
export class CvReviewPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly route = inject(ActivatedRoute);
  protected readonly cvId = this.route.snapshot.paramMap.get('id') ?? '';
  protected readonly plural = plural;

  protected readonly cv = signal<CvView | null>(null);
  /** undefined: not loaded yet; null: no review yet. */
  protected readonly review = signal<CvReview | null | undefined>(undefined);
  protected readonly loadError = signal('');
  protected readonly runError = signal('');
  protected readonly running = signal(false);
  protected readonly busy = signal(false);
  protected readonly decisions = signal<Record<string, Decision>>({});
  protected readonly editing = signal<string | null>(null);
  protected readonly done = signal<Applied | null>(null);
  protected draft = '';
  protected role = '';
  protected lang: 'fr' | 'en' = 'fr';
  protected job = '';

  protected readonly chosen = computed(() => Object.values(this.decisions()).filter((d) => d.action !== 'reject').length);
  protected readonly decided = computed(() => Object.keys(this.decisions()).length > 0);
  protected readonly scoreList = computed(() => {
    const s = this.review()?.scores;
    if (!s) return [];
    return [
      { key: 'content', label: 'Contenu', score: s.content },
      { key: 'presentation', label: 'Présentation', score: s.presentation },
      { key: 'ats', label: 'Logiciels de recrutement (ATS)', score: s.ats },
      { key: 'relevance', label: 'Pertinence pour le poste', score: s.relevance },
    ];
  });

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.loadError.set('');
    try {
      const cv = await this.api.get<CvView>(`/api/career/cvs/${this.cvId}`);
      this.cv.set(cv);
      this.role = cv.targetRole ?? '';
      const r = await this.api.get<CvReview | null>(`/api/career/cvs/${this.cvId}/review`);
      this.show(r ?? null);
      if (!r && this.route.snapshot.queryParamMap.get('lancer') === '1') void this.run();
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  protected async run(): Promise<void> {
    this.running.set(true);
    this.runError.set('');
    this.done.set(null);
    try {
      this.show(await this.api.post<CvReview>(`/api/career/cvs/${this.cvId}/review`, {
        lang: this.lang, targetRole: this.role.trim() || null, jobDescription: this.job.trim() || null,
      }));
    } catch (e) {
      this.runError.set(messageOf(e));
    } finally {
      this.running.set(false);
    }
  }

  protected prio(p: Priority) {
    return PRIORITY[p] ?? PRIORITY.medium;
  }

  protected day(iso: string): string {
    return new Date(iso).toLocaleDateString('fr-FR', { day: 'numeric', month: 'long' });
  }

  protected decide(c: Correction, action: Action): void {
    const next = { ...this.decisions() };
    const current = next[c.id];
    if (action === 'edit') {
      next[c.id] = { action, text: this.draft.trim() };
      this.editing.set(null);
    } else if (current?.action === action) {
      delete next[c.id];
    } else {
      next[c.id] = { action };
    }
    this.decisions.set(next);
  }

  protected startEdit(c: Correction): void {
    const d = this.decisions()[c.id];
    this.draft = d?.action === 'edit' && d.text ? d.text : c.suggestion;
    this.editing.set(c.id);
  }

  /** Accepts every correction not refused yet; the refused ones stay refused. */
  protected acceptAll(): void {
    const next = { ...this.decisions() };
    for (const c of this.review()?.corrections ?? []) {
      if (!next[c.id]) next[c.id] = { action: 'accept' };
    }
    this.decisions.set(next);
  }

  protected async apply(): Promise<void> {
    const r = this.review();
    const cv = this.cv();
    if (!r || !cv) return;
    this.busy.set(true);
    try {
      const decisions = Object.entries(this.decisions()).map(([id, d]) => ({ id, action: d.action, text: d.text ?? null }));
      const res = await this.api.post<Applied>(`/api/career/cvs/${this.cvId}/review/${r.id}/apply`, { version: cv.version, decisions });
      this.cv.set(res.cv);
      if (res.applied) {
        this.done.set(res);
        this.toast.ok('Nouvelle version du CV créée.');
      } else {
        this.toast.ok('Corrections refusées : le CV ne change pas.');
      }
      const again = await this.api.get<CvReview | null>(`/api/career/cvs/${this.cvId}/review`);
      this.show(again ?? null, false);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  /** A change of the « Chat RH » made a new version: this review is about the CV before it. */
  protected async chatApplied(cv: CvView): Promise<void> {
    this.cv.set(cv);
    try {
      const again = await this.api.get<CvReview | null>(`/api/career/cvs/${this.cvId}/review`);
      this.show(again ?? null, false);
    } catch {
      /* the review stays as it was */
    }
  }

  protected async undo(versionId: string): Promise<void> {
    this.busy.set(true);
    try {
      this.cv.set(await this.api.post<CvView>(`/api/career/cvs/${this.cvId}/versions/${versionId}/restore`, {}));
      this.done.set(null);
      this.toast.ok('Le CV d’avant la revue est revenu.');
      const again = await this.api.get<CvReview | null>(`/api/career/cvs/${this.cvId}/review`);
      this.show(again ?? null, false);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  private show(r: CvReview | null, resetForm = true): void {
    this.review.set(r);
    this.decisions.set(r?.decisions ?? {});
    this.editing.set(null);
    if (r && resetForm) {
      this.lang = r.lang;
      if (r.targetRole) this.role = r.targetRole;
    }
  }
}
