import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { AddedEntry, Adds, AnswerStep, ProfileQuestion } from './model';

/** What the person types, kept until the question is closed. */
interface Draft { answer: string; text: string; skills: string[] | null; entry: Partial<Record<'title' | 'type' | 'org' | 'dates' | 'text' | 'bullets' | 'tools', string>>; more: string; repo: string }
type Act = 'improve' | 'follow' | 'repo' | 'keep' | 'cv' | 'skip';

const WORK = [
  { v: 'client', label: 'Projet pour un client (freelance)' }, { v: 'personal', label: 'Projet personnel' }, { v: 'academic', label: 'Projet d’études' },
  { v: 'freelance', label: 'Mission freelance' }, { v: 'employment', label: 'Emploi en entreprise' }, { v: 'internship', label: 'Stage' },
];

/**
 * What the CV does not say, asked one question at a time. The answer is read as a recruiter would: the project or the job it
 * tells, the lines it is worth, one useful detail asked back, a public GitHub repository as proof. Nothing enters the profile
 * or the CV before the person has read it, changed what they want and said yes.
 */
@Component({
  selector: 'nr-profile-questions',
  imports: [Icon],
  styles: `
    section { display: flex; flex-direction: column; gap: 14px; min-width: 0; }
    .q { margin: 0; font: 600 15px/22px var(--font); overflow-wrap: anywhere; }
    .box { display: flex; flex-direction: column; gap: 10px; padding: 14px; border-radius: var(--r-md); background: var(--bg-brand-soft); font: 400 13px/18px var(--font); min-width: 0; }
    .box.ask { background: var(--bg-subtle); }
    .proof { display: flex; flex-direction: column; gap: 10px; margin-top: 10px; }
    .proof code { display: block; }
    .box ul { margin: 0; padding-inline-start: 18px; overflow-wrap: anywhere; }
    .skills { display: flex; flex-wrap: wrap; gap: 6px; }
    .sk { display: inline-flex; align-items: center; gap: 6px; min-height: 32px; padding: 0 10px; border: 1px solid var(--border-strong);
      border-radius: var(--r-full); background: #fff; color: var(--text-secondary); font: 500 12px/16px var(--font); cursor: pointer; text-align: start; }
    .sk[aria-pressed='true'] { border-color: var(--border-brand); color: var(--text-brand); font-weight: 600; }
    .two { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 10px; }
    textarea { min-height: 76px; }
    .input { background: #fff; }
    code { font-size: 11px; overflow-wrap: anywhere; color: var(--text-secondary); }
  `,
  template: `
    @if (q(); as q) {
      <section [class.card]="!bare()" aria-labelledby="h-pq">
        <div class="row between wrap" style="gap: 8px">
          <h2 [class.h16]="!bare()" [class.t13]="bare()" id="h-pq" style="margin: 0">{{ heading() }}</h2>
          @if (list().length > 1) {
            <span class="row" style="gap: 2px">
              <button class="ib ib-ghost ib-sm" type="button" aria-label="Question précédente" [disabled]="at() === 0" (click)="move(-1)"><svg nrIcon="chevron-left"></svg></button>
              <span class="c11 c-sec">{{ at() + 1 }} / {{ list().length }}</span>
              <button class="ib ib-ghost ib-sm" type="button" aria-label="Question suivante" [disabled]="at() === list().length - 1" (click)="move(1)"><svg nrIcon="chevron-right"></svg></button>
            </span>
          }
        </div>
        <div>
          <p class="q">{{ q.question }}</p>
          @if (q.why) { <p class="c11 c-sec" style="margin: 4px 0 0">{{ q.why }}</p> }
        </div>

        @if (q.kind === 'type') {
          <div class="skills" role="group" aria-label="Votre réponse">
            @for (w of JOB; track w.v) { <button class="sk" type="button" [disabled]="!!busy()" (click)="typed(q, w.v)">{{ w.label }}</button> }
          </div>
          <div><button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="skip(q)">Passer</button></div>
        } @else if (q.status === 'answered' && !editing()) {
          @if (waits(q); as s) {
            <div class="box ask" role="status">
              <b class="t13">{{ s.question }}</b>
              @if (s.choices.length) {
                <div class="skills">@for (c of s.choices; track c.value) { <button class="sk" type="button" [disabled]="!!busy()" (click)="follow(q, c.value)">{{ c.label }}</button> }</div>
                <div><button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="follow(q, '')">Je ne sais pas</button></div>
              } @else {
                @if (s.kind === 'repo') {
                  <label class="field"><span class="sr-only">Adresse du dépôt</span><span class="input"><input type="url" maxlength="300" placeholder="https://github.com/votre-nom/votre-projet"
                    [value]="draft(q).more" (input)="patch(q, { more: $any($event.target).value })" (keydown.enter)="follow(q, draft(q).more)" /></span>
                    <span class="hint">Dépôts publics seulement. Nous lisons le code et la documentation, jamais vos fichiers de configuration secrets.</span></label>
                } @else {
                  <label class="field"><span class="sr-only">Votre précision</span><span class="input area"><textarea rows="2" maxlength="1000" [value]="draft(q).more"
                    (input)="patch(q, { more: $any($event.target).value })"></textarea></span></label>
                }
                <div class="row wrap" style="gap: 8px">
                  <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || draft(q).more.trim().length < 2" (click)="follow(q, draft(q).more)">
                    @if (busy() === 'follow') { <span class="spin"></span>{{ s.kind === 'repo' ? 'Nous lisons le dépôt…' : 'Lecture…' }} } @else { {{ s.kind === 'repo' ? 'Lire ce dépôt' : 'Répondre' }} }</button>
                  <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="follow(q, '')">{{ s.kind === 'repo' ? 'Je n’en ai pas' : 'Passer' }}</button>
                </div>
              }
            </div>
          }

          @if (q.repo; as r) {
            <details class="box ask" [open]="!waits(q)">
              <summary class="t13" style="cursor: pointer"><b>Lu dans le dépôt « {{ r.name }} »</b></summary>
              <div class="proof">
                @if (r.note) { <span>{{ r.note }}</span> }
                @if (r.architecture) { <span>{{ r.architecture }}</span> }
                @if (r.features.length) {
                  <div><b>Fait, avec le fichier qui le montre</b><ul>@for (f of r.features; track $index) { <li>{{ f.text }} <code>{{ f.file }}</code></li> }</ul></div>
                }
                @if (r.planned.length) { <div><b>Annoncé, mais pas trouvé dans le code</b><ul>@for (p of r.planned; track $index) { <li class="c-sec">{{ p }}</li> }</ul></div> }
                @if (r.practices.length) { <span><b>Bonnes pratiques :</b> {{ r.practices.join(', ') }}</span> }
                @if (!r.mine || r.contributors > 1 || r.fork) {
                  <span class="c-sec">{{ r.contributors > 1 ? r.contributors + ' personnes ont écrit ce code' : 'Ce dépôt est au nom de « ' + r.owner + ' »' }}@if (r.share !== null) {, dont vous pour {{ r.share }}&nbsp;% des modifications}. Nous n’écrivons comme votre travail que ce que vous dites avoir fait.</span>
                }
              </div>
            </details>
          }

          @if (q.note) { <p class="callout warn" style="margin: 0" role="status"><svg nrIcon="info"></svg><span>{{ q.note }}</span></p> }
          @if (q.adds; as adds) {
            <div class="box">
              @if (adds.entries?.[0]; as e) {
                <b class="t13">{{ e.into ? 'À ajouter à « ' + e.title + ' »' : e.kind === 'project' ? 'Nouveau projet pour votre CV' : e.kind === 'job' ? 'Nouvelle expérience pour votre CV' : 'Nouvelle formation' }}</b>
                <span class="c11 c-sec">Relisez et corrigez : chaque ligne doit être vraie.</span>
                @if (!e.into) {
                  <label class="field"><span class="lbl">Titre</span><span class="input"><input type="text" maxlength="160" [value]="field(q, e, 'title')" (input)="put(q, 'title', $any($event.target).value)" /></span></label>
                  <div class="two">
                    @if (e.kind !== 'education') {
                      <label class="field"><span class="lbl">Cadre</span><span class="sel"><select (change)="put(q, 'type', $any($event.target).value)">
                        <option value="" [selected]="!field(q, e, 'type')">À préciser</option>
                        @for (w of WORK; track w.v) { <option [value]="w.v" [selected]="field(q, e, 'type') === w.v">{{ w.label }}</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                    }
                    <label class="field"><span class="lbl">{{ e.kind === 'project' ? 'Client ou cadre' : 'Entreprise' }}</span><span class="input"><input type="text" maxlength="120" [value]="field(q, e, 'org')" (input)="put(q, 'org', $any($event.target).value)" /></span></label>
                    <label class="field"><span class="lbl">Dates</span><span class="input"><input type="text" maxlength="60" placeholder="2024 – 2025" [value]="field(q, e, 'dates')" (input)="put(q, 'dates', $any($event.target).value)" /></span></label>
                  </div>
                }
                <label class="field"><span class="lbl">En une phrase</span><span class="input area"><textarea rows="2" maxlength="600" [value]="field(q, e, 'text')" (input)="put(q, 'text', $any($event.target).value)"></textarea></span></label>
                @if (e.kind !== 'education') {
                  <label class="field"><span class="lbl">Ce que vous avez fait, une ligne par point</span><span class="input area"><textarea rows="4" maxlength="1600" [value]="field(q, e, 'bullets')" (input)="put(q, 'bullets', $any($event.target).value)"></textarea></span></label>
                  <label class="field"><span class="lbl">Outils</span><span class="input"><input type="text" maxlength="400" [value]="field(q, e, 'tools')" (input)="put(q, 'tools', $any($event.target).value)" /></span></label>
                }
              } @else {
                <b class="t13">{{ q.improved ? 'Votre réponse, mise au propre' : 'Votre réponse' }}</b>
                <span class="input area"><textarea rows="3" maxlength="1200" aria-label="Votre réponse" [value]="text(q)" (input)="patch(q, { text: $any($event.target).value })"></textarea></span>
                <span class="c11 c-sec">{{ q.improved ? 'Relisez-la et corrigez-la : elle ne doit dire que la vérité.' : 'Nous gardons vos mots.' }}</span>
              }
              @if (adds.skills?.length) {
                <span class="lbl">Compétences</span>
                <span class="skills" role="group" aria-label="Compétences à ajouter">
                  @for (s of adds.skills; track s.name) {
                    <button class="sk" type="button" [attr.aria-pressed]="picked(q, adds).includes(s.name)" (click)="toggle(q, adds, s.name)">
                      <svg [nrIcon]="picked(q, adds).includes(s.name) ? 'check' : 'plus'" class="ic-12"></svg>{{ s.name }}</button>
                  }
                </span>
              }
              @for (l of adds.languages ?? []; track l.name) { <span>Langue : <b>{{ l.name }}</b></span> }
            </div>
            @if (proving() && !q.repo) {
              <div class="box ask">
                <label class="field"><span class="lbl">Adresse du dépôt GitHub</span><span class="input"><input type="url" maxlength="300" placeholder="https://github.com/votre-nom/votre-projet"
                  [value]="draft(q).repo" (input)="patch(q, { repo: $any($event.target).value })" /></span></label>
                <div><button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy() || draft(q).repo.trim().length < 10" (click)="prove(q)">
                  @if (busy() === 'repo') { <span class="spin"></span>Nous lisons le dépôt… } @else { Lire ce dépôt }</button></div>
              </div>
            }
            <div class="row wrap" style="gap: 8px">
              <button class="btn btn-sm" [class.btn-primary]="!waits(q)" [class.btn-secondary]="!!waits(q)" type="button" [disabled]="!!busy()" (click)="keep(q, adds, true)">
                @if (busy() === 'cv') { <span class="spin"></span> } @else { <svg nrIcon="check"></svg> }Ajouter à mon profil et à mon CV</button>
              <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="keep(q, adds, false)">@if (busy() === 'keep') { <span class="spin"></span> }Profil seulement</button>
              @if (!q.repo && adds.entries?.length && waits(q)?.kind !== 'repo' && !proving()) {
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="proving.set(true)"><svg nrIcon="code"></svg>Ajouter un dépôt GitHub</button>
              }
              <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="editing.set(true)">Changer ma réponse</button>
              <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="skip(q)">Ne rien ajouter</button>
            </div>
          } @else {
            <p class="callout" style="margin: 0" role="status"><svg nrIcon="check"></svg>C’est noté. Il n’y a rien à ajouter à votre profil.</p>
            <div class="row wrap" style="gap: 8px">
              <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy()" (click)="skip(q)">Continuer</button>
              <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="editing.set(true)">Changer ma réponse</button>
            </div>
          }
        } @else {
          <label class="field"><span class="sr-only">Votre réponse</span>
            <span class="input area"><textarea rows="4" maxlength="2000" placeholder="Répondez avec vos mots : le projet, ce que vous avez fait, les outils." [value]="answer(q)"
              (input)="patch(q, { answer: $any($event.target).value })"></textarea></span></label>
          <div class="row wrap" style="gap: 8px">
            <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || answer(q).trim().length < 2" (click)="improve(q)">
              @if (busy() === 'improve') { <span class="spin"></span>Nous lisons votre réponse… } @else { <svg nrIcon="sparkle"></svg>Répondre }</button>
            <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="skip(q)">Passer</button>
          </div>
          <span class="hint">Rien n’est ajouté à votre profil ni à votre CV sans votre accord.</span>
        }
      </section>
    }
  `,
})
export class ProfileQuestions {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  readonly questions = input.required<ProfileQuestion[]>();
  readonly heading = input('Complétez votre profil');
  /** Inside another card: no frame of its own. */
  readonly bare = input(false);
  /** The profile has changed, or a question is closed: the page asks for its data again. */
  readonly changed = output<{ added: boolean; inCv?: boolean }>();

  protected readonly WORK = WORK;
  protected readonly JOB = WORK.slice(3).sort((a, b) => Number(b.v === 'employment') - Number(a.v === 'employment'));
  protected readonly index = signal(0);
  protected readonly busy = signal<Act | null>(null);
  protected readonly editing = signal(false);
  protected readonly proving = signal(false);
  private readonly drafts = signal<Record<string, Partial<Draft>>>({});
  /** The answers just read and the questions just closed, before the page has its new data. */
  private readonly mine = signal<Record<string, ProfileQuestion | null>>({});

  protected readonly list = computed(() => {
    const mine = this.mine();
    return this.questions().map((q) => (q.id in mine ? mine[q.id] : q))
      .filter((q): q is ProfileQuestion => !!q && (q.status === 'open' || q.status === 'answered'));
  });
  protected readonly at = computed(() => Math.min(this.index(), Math.max(0, this.list().length - 1)));
  protected readonly q = computed<ProfileQuestion | undefined>(() => this.list()[this.at()]);

  protected move(by: number): void {
    this.index.set(this.at() + by);
    this.editing.set(false);
    this.proving.set(false);
  }

  // ---------------------------------------------------------------- what is typed

  protected draft(q: ProfileQuestion): Draft {
    return { answer: '', text: '', skills: null, entry: {}, more: '', repo: '', ...this.drafts()[q.id] };
  }

  protected answer(q: ProfileQuestion): string {
    return this.drafts()[q.id]?.answer ?? q.answer ?? '';
  }

  protected text(q: ProfileQuestion): string {
    return this.drafts()[q.id]?.text ?? q.improved ?? q.answer ?? '';
  }

  protected picked(q: ProfileQuestion, adds: Adds): string[] {
    return this.drafts()[q.id]?.skills ?? (adds.skills ?? []).map((s) => s.name);
  }

  protected toggle(q: ProfileQuestion, adds: Adds, skill: string): void {
    const now = this.picked(q, adds);
    this.patch(q, { skills: now.includes(skill) ? now.filter((s) => s !== skill) : [...now, skill] });
  }

  protected patch(q: ProfileQuestion, part: Partial<Draft>): void {
    this.drafts.update((d) => ({ ...d, [q.id]: { ...d[q.id], ...part } }));
  }

  protected field(q: ProfileQuestion, e: AddedEntry, f: keyof Draft['entry']): string {
    const typed = this.drafts()[q.id]?.entry?.[f];
    if (typed !== undefined) return typed;
    return f === 'bullets' ? (e.bullets ?? []).join('\n') : f === 'tools' ? (e.tools ?? []).join(', ') : e[f] ?? '';
  }

  protected put(q: ProfileQuestion, f: keyof Draft['entry'], value: string): void {
    this.patch(q, { entry: { ...this.drafts()[q.id]?.entry, [f]: value } });
  }

  /** The follow-up that waits for an answer, if any. */
  protected waits(q: ProfileQuestion): AnswerStep | null {
    const last = q.steps?.at(-1);
    return q.ask && last && !last.skipped && last.answer === null ? last : null;
  }

  // ---------------------------------------------------------------- the server

  private ask(act: Act, q: ProfileQuestion, path: string, body: object): Promise<void> {
    return this.act(act, async () => {
      const view = await this.api.post<ProfileQuestion>(`/api/career/paths/questions/${q.id}/${path}`, body);
      // A new proposal: what was typed over the old one no longer fits, the answer stays
      this.drafts.update((d) => ({ ...d, [q.id]: { answer: view.answer ?? '' } }));
      this.mine.update((m) => ({ ...m, [q.id]: view }));
      this.editing.set(false);
      this.proving.set(false);
    });
  }

  protected improve(q: ProfileQuestion): Promise<void> {
    return this.ask('improve', q, 'answer', { answer: this.answer(q).trim() });
  }

  protected follow(q: ProfileQuestion, answer: string): Promise<void> {
    return this.ask('follow', q, 'follow', { answer: answer.trim() });
  }

  protected prove(q: ProfileQuestion): Promise<void> {
    return this.ask('repo', q, 'repo', { url: this.draft(q).repo.trim() });
  }

  /** « Emploi, stage ou freelance ? » on a line of the profile: one click settles it. */
  protected typed(q: ProfileQuestion, type: string): Promise<void> {
    return this.act('improve', async () => {
      await this.api.post(`/api/career/paths/questions/${q.id}/answer`, { answer: type });
      this.close(q);
      this.toast.ok('C’est noté dans votre profil.');
      this.changed.emit({ added: true });
    });
  }

  protected keep(q: ProfileQuestion, adds: Adds, toCv: boolean): Promise<void> {
    return this.act(toCv ? 'cv' : 'keep', async () => {
      const e = adds.entries?.[0];
      const lines = (f: 'bullets' | 'tools', by: RegExp) => this.field(q, e!, f).split(by).map((x) => x.trim()).filter(Boolean);
      const entry = e ? {
        title: this.field(q, e, 'title'), type: this.field(q, e, 'type'), org: this.field(q, e, 'org'), dates: this.field(q, e, 'dates'),
        text: this.field(q, e, 'text'), ...(e.kind === 'education' ? {} : { bullets: lines('bullets', /\n/), tools: lines('tools', /,/) }),
      } : null;
      const kept = await this.api.post<{ inCv: boolean }>(`/api/career/paths/questions/${q.id}/keep`,
        { text: e ? null : this.text(q).trim(), skills: this.picked(q, adds), entry, toCv });
      this.close(q);
      this.toast.ok(kept.inCv ? 'Ajouté à votre profil et à votre CV.' : toCv ? 'Ajouté à votre profil. Votre CV n’a pas changé.' : 'Ajouté à votre profil.');
      this.changed.emit({ added: true, inCv: kept.inCv });
    });
  }

  protected skip(q: ProfileQuestion): Promise<void> {
    return this.act('skip', async () => {
      await this.api.post(`/api/career/paths/questions/${q.id}/skip`);
      this.close(q);
      this.changed.emit({ added: false });
    });
  }

  private close(q: ProfileQuestion): void {
    this.mine.update((m) => ({ ...m, [q.id]: null }));
    this.editing.set(false);
    this.proving.set(false);
  }

  private async act(name: Act, work: () => Promise<void>): Promise<void> {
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
