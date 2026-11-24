import { Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CvPreview } from './cv-sheet';
import { CONTRACTS, CvView, InterviewView, Lang, ProfileView, WORK_MODES, draft, label, levelLabel } from './model';

/** S24: what the interview kept, the points to check, then the CV is made with the AI. */
@Component({
  selector: 'nr-career-review',
  imports: [RouterLink, Icon, CvPreview],
  styleUrl: '../../../design/boards/S24-onboarding-review.css',
  template: `
    <main class="main">
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!profile()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      } @else {
        @let pv = profile()!;
        @let d = pv.doc;
        <div class="ph">
          <div class="hd"><span class="ov c-brand">Fin de l’entretien</span><h1 class="d28">Relisez, puis créez votre CV</h1>
            <p class="b13 c-sec">Voici ce que nous avons retenu de vos réponses. Rien n’est créé avant votre accord, et tout reste modifiable ensuite.</p></div>
          @if (d.checks.length) { <span class="badge bd-w"><span class="dot"></span>{{ plural(d.checks.length, 'point à vérifier', 'points à vérifier') }}</span> }
        </div>
        <div class="cols">
          <div class="mc">
            @if (pending()) {
              <div class="callout warn" role="status"><svg nrIcon="info"></svg><span>{{ plural(pending(), 'proposition attend', 'propositions attendent') }} votre choix dans l’entretien.
                <a routerLink="/app/entretien-de-depart">Les voir</a></span></div>
            }
            @if (d.checks.length) {
              <section class="card" aria-labelledby="h-check">
                <div class="row"><svg nrIcon="info" class="c-warn"></svg><h2 class="h16" id="h-check">À vérifier avant de créer</h2></div>
                @for (c of d.checks; track c.id) {
                  <div class="vf">
                    <p class="p13">{{ c.text }}</p>
                    <div class="row"><a class="btn btn-ghost btn-sm" routerLink="/app/profil">Corriger</a>
                      <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="checked(c.id)">C’est juste</button></div>
                  </div>
                }
              </section>
            }
            <section class="card" aria-labelledby="h-profile">
              <div class="card-h"><h2 class="h16" id="h-profile">Votre profil</h2><a class="c11s" routerLink="/app/profil">Modifier</a></div>
              <div>
                @for (r of rows(); track r.k) {
                  <div class="pr" style="grid-template-columns: 150px minmax(0, 1fr)"><span class="k">{{ r.k }}</span><span class="b13" [class.c-sec]="!r.v">{{ r.v || 'Pas encore renseigné' }}</span></div>
                }
                <div class="pr" style="grid-template-columns: 150px minmax(0, 1fr)"><span class="k">Compétences</span>
                  <div class="sk2">
                    @for (g of groups(); track g.name) {
                      <div class="row wrap">@if (g.name) {<span class="c11s c-sec">{{ g.name }}</span>}
                        @for (s of g.skills; track s) { <span class="chip static">{{ s }}</span> }</div>
                    } @empty { <span class="b13 c-sec">Pas encore de compétence</span> }
                  </div></div>
              </div>
            </section>
            <section class="card" aria-labelledby="h-cvsec">
              <div class="card-h"><h2 class="h16" id="h-cvsec">Votre CV : ce qui sera écrit</h2><span class="c11 c-sec">Modèle Original · français et anglais</span></div>
              <div class="grid3">
                <div class="st"><span class="row between"><b class="t13">Résumé</b><span class="badge bd-n">À la création</span></span><span class="p12 c-sec">2 ou 3 phrases, écrites par l’IA à partir de votre profil.</span></div>
                @for (s of sectionTiles(); track s.title) {
                  <div class="st"><span class="row between"><b class="t13">{{ s.title }}</b><span class="c11m c-sec">{{ s.n }}</span></span><span class="p12 c-sec">{{ s.text }}</span></div>
                }
              </div>
              <p class="c11 c-sec">L’IA reformule vos mots, sans rien ajouter : aucun chiffre, outil ou diplôme que vous n’avez pas donné.</p>
            </section>
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-prev">
              <div class="card-h"><h2 class="h16" id="h-prev">Aperçu du CV</h2></div>
              <span class="c11 c-sec">Brouillon avec les mots de votre profil · rien n’est encore créé</span>
              <nr-cv-preview [tree]="preview()" [lang]="lang()" />
            </section>
            @if (creating()) {
              <div class="callout brand" role="status"><span class="row"><span class="spin"></span>L’IA écrit votre CV en français et en anglais. Cela peut prendre une minute.</span></div>
            }
            <button class="btn btn-primary btn-lg btn-block" type="button" [disabled]="busy() || empty()" (click)="create()">
              {{ hasCv() ? 'Refaire mon CV depuis le profil' : 'Créer mon CV' }}<svg nrIcon="arrow-right"></svg></button>
            @if (empty()) { <p class="c11 c-warn">Votre profil est vide : répondez d’abord à quelques questions.</p> }
            @if (interview()?.status === 'active') { <a class="btn btn-secondary btn-block" routerLink="/app/entretien-de-depart">Revenir à l’entretien</a> }
            <p class="c11 c-sec">Vous pourrez tout modifier dans Profil et CV. {{ hasCv() ? 'Votre CV actuel reste dans l’historique des versions.' : '' }}</p>
            <div class="hero"><span class="ov c-lime">Ensuite</span><b class="t14">Vos premières offres</b>
              <p class="p13 c-onbm">Bientôt : la recherche partira de votre profil, et les offres les plus proches arriveront en premier.</p></div>
          </aside>
        </div>
      }
    </main>
  `,
})
export class CareerReview {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly toaster = inject(Toaster);

  protected readonly profile = signal<ProfileView | null>(null);
  protected readonly interview = signal<InterviewView | null>(null);
  protected readonly hasCv = signal(false);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly creating = signal(false);
  protected readonly lang = signal<Lang>('fr');
  protected readonly plural = plural;

  protected readonly pending = computed(() => this.interview()?.pending ?? 0);
  protected readonly empty = computed(() => {
    const d = this.profile()?.doc;
    return !d || (!d.target && !d.entries.length);
  });
  protected readonly preview = computed(() => {
    const u = this.auth.user();
    return draft(this.profile()!.doc, u?.displayName ?? '', u?.email ?? '', this.lang());
  });
  protected readonly rows = computed(() => {
    const d = this.profile()!.doc;
    return [
      { k: 'Poste visé', v: d.target },
      { k: 'Aussi ouvert à', v: d.alsoOpen },
      { k: 'Ville et rythme', v: [d.city, d.workModes.map((m) => label(WORK_MODES, m).toLowerCase()).join(', ')].filter(Boolean).join(' · ') },
      { k: 'Disponible', v: d.available },
      { k: 'Contrat', v: d.contracts.map((c) => label(CONTRACTS, c)).join(', ') },
      { k: 'Ce qui compte pour vous', v: d.priorities },
      { k: 'Langues', v: d.languages.map((l) => l.name + (l.level ? ` (${levelLabel(l.level)})` : '')).join(' · ') },
    ];
  });
  protected readonly groups = computed(() => {
    const map = new Map<string, string[]>();
    for (const s of this.profile()!.doc.skills) map.set(s.group, [...(map.get(s.group) ?? []), s.name]);
    return [...map].map(([name, skills]) => ({ name, skills }));
  });
  protected readonly sectionTiles = computed(() => {
    const d = this.profile()!.doc;
    const of = (k: string) => d.entries.filter((e) => e.kind === k);
    const names = (k: string) => of(k).map((e) => e.org || e.title).slice(0, 3).join(', ');
    return [
      { title: 'Formation', n: of('education').length, text: names('education') || 'Rien pour l’instant.' },
      { title: 'Expériences', n: of('job').length, text: names('job') || 'Rien pour l’instant.' },
      { title: 'Projets', n: of('project').length, text: names('project') || 'Rien pour l’instant.' },
      { title: 'Compétences', n: d.skills.filter((s) => s.onCv).length, text: d.skills.length ? 'Rangées en groupes par l’IA.' : 'Rien pour l’instant.' },
      { title: 'Langues', n: d.languages.length, text: d.languages.map((l) => l.name).join(', ') || 'Rien pour l’instant.' },
    ];
  });

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.profile.set(await this.api.get<ProfileView>('/api/career/profile'));
      const [iv, cv] = await Promise.all([
        this.api.get<InterviewView>('/api/career/interview').catch(() => null),
        this.api.get<CvView>('/api/career/cv').catch(() => null),
      ]);
      this.interview.set(iv);
      this.lang.set(iv?.language ?? 'fr');
      this.hasCv.set(!!cv);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async checked(id: string): Promise<void> {
    const pv = this.profile();
    if (!pv) return;
    this.busy.set(true);
    try {
      this.profile.set(await this.api.put<ProfileView>('/api/career/profile', { ...pv.doc, checks: pv.doc.checks.filter((c) => c.id !== id) }));
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async create(): Promise<void> {
    this.busy.set(true);
    this.creating.set(true);
    try {
      if (this.interview()?.status === 'active') {
        await this.api.post('/api/career/interview/finish').catch((e) => {
          if (!(e instanceof ApiError && e.code === 'no_active_interview')) throw e;
        });
      }
      const cv = await this.api.post<CvView>('/api/career/cv/create', { language: this.lang(), email: this.auth.user()?.email ?? '' });
      if (cv.aiError) this.toaster.error(cv.aiError);
      else this.toaster.ok('Votre CV est prêt');
      await this.router.navigateByUrl('/app/premiers-pas/offres');
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
      this.creating.set(false);
    }
  }
}
