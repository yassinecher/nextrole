import { Component, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDateTime, fmtDay, fmtDayShort, fmtTime, tunisDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { ExperienceView } from '../paths/experience';
import { API, Item, NOT_SENT } from './auto-model';
import { companySlug } from './model';
import { OfferQuestions } from './offer-questions';
import { OwnAddress } from './own-address';

/** « aujourd’hui à 14:10 », « demain à 09:42 », « jeu. 17 déc. à 10:05 ». */
export function whenText(at: string): string {
  const day = tunisDay(at);
  const name = day === tunisDay(new Date()) ? 'aujourd’hui' : day === tunisDay(new Date(Date.now() + 86_400_000)) ? 'demain' : fmtDayShort(at);
  return `${name} à ${fmtTime(at)}`;
}

/**
 * One prepared application: why this offer, where the address comes from, the mail, the letter and the CV as they will
 * leave. Nothing leaves before « Approuver » or « Envoyer maintenant ».
 */
@Component({
  selector: 'nr-auto-item',
  imports: [FormsModule, RouterLink, Icon, ExperienceView, OfferQuestions, OwnAddress],
  styles: `
    :host { display: block; min-width: 0; }
    .ai { gap: 12px; }
    .ai-h { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: flex-start; }
    .ai-h > div { flex: 1 1 220px; min-width: 0; }
    .ai-h h3 { margin: 0; font: 600 15px/21px var(--font); overflow-wrap: anywhere; }
    .ai-h input { width: 18px; height: 18px; margin: 2px 0 0; flex: none; accent-color: var(--bg-brand-emphasis); }
    .why { margin: 0; font: 400 13px/19px var(--font); overflow-wrap: anywhere; }
    .sk { display: flex; flex-wrap: wrap; gap: 6px; }
    .t { display: inline-flex; align-items: center; gap: 4px; min-height: 24px; padding: 2px 8px; border-radius: var(--r-sm); font: 500 12px/16px var(--font); }
    .t.ok { background: var(--bg-success); color: var(--text-brand); }
    .t.no { border: 1px dashed var(--border-strong); color: var(--text-secondary); }
    .to { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; font: 400 13px/18px var(--font); }
    .to b { overflow-wrap: anywhere; }
    .letter { white-space: pre-wrap; overflow-wrap: anywhere; margin: 0; padding: 12px 14px; max-height: 280px; overflow: auto; border-radius: var(--r-md); background: var(--bg-subtle); font: 400 13px/20px var(--font); }
    .form, .more, .talk { display: flex; flex-direction: column; gap: 14px; padding-top: 12px; border-top: 1px solid var(--border-default); }
    .talk { gap: 10px; }
    .checks { margin: 0; align-items: flex-start; }
    .checks ul { margin: 6px 0 0; padding-left: 0; list-style: none; display: flex; flex-wrap: wrap; gap: 6px 14px; }
    .checks li { display: inline-flex; align-items: center; gap: 6px; }
    .quality { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
    .quality ul { flex-basis: 100%; margin: 2px 0 0; padding-left: 18px; }
    .msgs { display: flex; flex-direction: column; gap: 8px; max-height: 360px; overflow: auto; }
    .msg { max-width: 85%; padding: 8px 12px; border-radius: var(--r-md); font: 400 13px/19px var(--font); white-space: pre-wrap; overflow-wrap: anywhere; }
    .msg.me { align-self: flex-end; background: var(--bg-brand-subtle, var(--bg-success)); }
    .msg.ai { align-self: flex-start; background: var(--bg-subtle); }
    .msg .c11 { display: block; margin-top: 4px; }
    .ideas { display: flex; flex-wrap: wrap; gap: 6px; }
  `,
  template: `
    @let i = item();
    <article class="card ai" [attr.aria-label]="i.title">
      <div class="ai-h">
        @if (selectable()) { <input type="checkbox" [checked]="selected()" (change)="select.emit(!selected())" [attr.aria-label]="'Sélectionner ' + i.title" /> }
        <div><h3>{{ i.title }}</h3>
          <span class="c11 c-sec">@if (i.company && slug(i.company); as s) { <a [routerLink]="['/app/entreprises', s]">{{ i.company }}</a> } @else { {{ i.company || 'Entreprise non précisée' }} } · préparée le {{ fmtDay(i.createdAt) }}@if (i.url) { · <a [href]="i.url" target="_blank" rel="noopener noreferrer">{{ i.type === 'spontaneous' ? 'voir son site' : 'voir l’annonce' }}</a> }</span></div>
        <span class="badge" [class.bd-a]="i.type === 'spontaneous'" [class.bd-n]="i.type !== 'spontaneous'">{{ i.type === 'spontaneous' ? 'Candidature spontanée' : 'Réponse à une offre' }}</span>
        @if (i.score) { <span class="badge" [class.bd-s]="i.score >= 70" [class.bd-n]="i.score < 70" [attr.aria-label]="i.score + ' % de correspondance avec votre profil'">{{ i.score }}&nbsp;%</span> }
      </div>

      @if (i.status === 'planned' && i.sendAt) {
        <p class="callout brand" style="margin: 0" role="status"><svg nrIcon="clock"></svg><span>Départ prévu <b>{{ when(i.sendAt) }}</b>, aux heures de bureau.</span></p>
      } @else if (i.status === 'sent' && i.channel === 'mail') {
        <p class="callout brand" style="margin: 0"><svg nrIcon="check"></svg><span>Envoyée le {{ fmtDateTime(i.sentAt) }} à <b>{{ i.to }}</b></span></p>
      } @else if (i.error && i.status !== 'sending' && i.status !== 'skipped') {
        <p class="callout" style="margin: 0" [class.danger]="i.status === 'failed'" [class.warn]="i.status !== 'failed'" role="note"><svg nrIcon="info"></svg><span>{{ NOT_SENT[i.error] ?? 'L’e-mail n’est pas parti. Réessayez.' }}</span></p>
      }

      @if (pending()) {
        @if (i.fit?.why) { <p class="why"><b>{{ i.type === 'spontaneous' ? 'Pourquoi cette entreprise :' : 'Pourquoi cette offre :' }}</b> {{ i.fit!.why }}</p> }
        @if (i.fit?.matched?.length || i.fit?.missing?.length) {
          <div class="sk">
            @for (s of i.fit!.matched ?? []; track s) { <span class="t ok"><svg nrIcon="check" class="ic-12"></svg>{{ s }}</span> }
            @for (s of i.fit!.missing ?? []; track s) { <span class="t no" title="Pas dans votre profil">{{ s }}</span> }
          </div>
        }
        @if ((i.fit?.experience?.asked ?? 0) > 0) { <nr-experience [compared]="i.fit!.experience!" /> }
        @if (i.fit?.quality; as q) {
          <div class="quality" role="group" aria-label="Qualité de la candidature">
            <span class="badge" [class.bd-s]="q.cv >= 90" [class.bd-w]="q.cv < 90">CV pour ce poste : {{ q.cv }}&nbsp;%</span>
            <span class="badge" [class.bd-s]="q.letter >= 90" [class.bd-w]="q.letter < 90">Lettre : {{ q.letter }}&nbsp;%</span>
            @if (q.left.length) {
              <ul class="c12 c-sec">@for (p of q.left.slice(0, 4); track p.text) { <li>{{ p.text }}</li> }</ul>
            }
          </div>
        }
        @if (i.checkWords.length) {
          <div class="callout warn checks" role="note"><svg nrIcon="eye"></svg>
            <div><span>À vérifier, votre CV ne le dit pas. Si c’est vrai, dites-le : il ne sera plus signalé.</span>
              <ul>@for (w of i.checkWords; track w) {
                <li><b>{{ w }}</b>@if (['review', 'failed', 'planned'].includes(i.status) && !w.includes('(')) { <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="confirm(w)"><svg nrIcon="check" class="ic-12"></svg>C’est vrai pour moi</button> }</li>
              }</ul></div>
          </div>
        }
        @if (i.channel === 'mail') {
          <span class="to"><svg nrIcon="mail" class="ic-14 c-sec"></svg><b>{{ i.to }}</b>
            <span class="c11 c-sec">@switch (i.contact?.source) { @case ('offer') { donnée par l’offre } @case ('site') { trouvée sur <a [href]="i.contact!.url" target="_blank" rel="noopener noreferrer">le site de l’entreprise</a> } @case ('web') { lue sur <a [href]="i.contact!.url" target="_blank" rel="noopener noreferrer">une page publique</a> } @case ('person') { écrite par vous } }</span></span>
        } @else {
          <p class="callout" style="margin: 0"><svg nrIcon="external"></svg><span><b>Recommandée, pas automatique :</b> cette offre n’a pas d’adresse e-mail publique. Ouvrez-la et cliquez « Postuler » sur son site : la lettre et le CV sont prêts.</span></p>
          @if (i.company && ['review', 'failed'].includes(i.status)) { <nr-own-address [company]="i.company" label="Écrire l’e-mail" [working]="busy() === 'address'" [blocked]="!!busy()" (use)="address($event)" /> }
        }
      }

      @if (open() && pending()) {
        @if (i.channel === 'mail') {
          <div class="form">
            <label class="field"><span class="lbl">À</span><span class="input"><input type="email" [(ngModel)]="edit.to" [name]="'to' + i.id" maxlength="254" [readonly]="i.status === 'planned'" /></span></label>
            @if (i.contact?.others?.length && i.status !== 'planned') {
              <span class="row wrap" style="gap: 6px"><span class="c11 c-sec">Autres adresses trouvées :</span>
                @for (o of i.contact!.others; track o.email) { <button class="chip" type="button" (click)="edit.to = o.email">{{ o.email }}</button> }</span>
            }
            <label class="field"><span class="lbl">Objet</span><span class="input"><input type="text" [(ngModel)]="edit.subject" [name]="'s' + i.id" maxlength="200" [readonly]="i.status === 'planned'" /></span></label>
            <label class="field"><span class="lbl">E-mail</span><span class="input area"><textarea rows="9" [(ngModel)]="edit.body" [name]="'b' + i.id" maxlength="8000" [readonly]="i.status === 'planned'"></textarea></span></label>
            <label class="field"><span class="lbl">Lettre, jointe en PDF</span><span class="input area"><textarea rows="12" [(ngModel)]="edit.letter" [name]="'l' + i.id" maxlength="6000" [readonly]="i.status === 'planned'" placeholder="Sans lettre, seul le CV part avec l’e-mail."></textarea></span></label>
          </div>
        } @else {
          <p class="letter">{{ i.body }}</p>
        }
      }

      @if (asking() && i.applicationId && pending()) {
        <div class="more">
          <nr-offer-questions [applicationId]="i.applicationId" [made]="i.letter" staleText="Refaites cette candidature pour en tenir compte." [withExperience]="false" (stale)="stale.set($event)" />
          @if (stale() && i.status !== 'planned') {
            <button class="btn btn-primary btn-sm" type="button" style="align-self: flex-start" [disabled]="!!busy()" (click)="remake()">@if (busy() === 'remake') { <span class="spin"></span>Nous refaisons le CV et la lettre… } @else { <svg nrIcon="refresh"></svg>Refaire avec mes réponses }</button>
          }
        </div>
      }

      @if (talking() && i.applicationId && ['review', 'failed', 'planned'].includes(i.status)) {
        <section class="talk" [attr.aria-label]="'Retravailler avec l’IA : ' + i.title">
          <b class="b13">Retravailler avec l’IA</b>
          <span class="c11 c-sec">Dites ce que vous voulez changer. L’IA refait le CV, la lettre ou l’e-mail, sans rien inventer. Rien ne part avant votre accord.</span>
          @if (i.talk?.length) {
            <div class="msgs" role="log" aria-live="polite">
              @for (m of i.talk!; track $index) {
                <div class="msg" [class.me]="m.role === 'user'" [class.ai]="m.role === 'assistant'">{{ m.text }}
                  @if (m.role === 'assistant' && m.parts && m.parts !== 'none') { <span class="c11 c-sec">{{ PARTS[m.parts] }}</span> }</div>
              }
            </div>
          }
          @if (busy() === 'talk') {
            <span class="row b13 c-sec" style="gap: 8px" role="status"><span class="spin"></span>L’IA refait votre candidature… environ une minute.</span>
          } @else {
            @if (!i.talk?.length) {
              <div class="ideas">@for (t of IDEAS; track t) { <button class="chip" type="button" (click)="ask = t">{{ t }}</button> }</div>
            }
            <label class="field"><span class="lbl">Votre demande</span><span class="input area"><textarea rows="3" [(ngModel)]="ask" [name]="'t' + i.id" maxlength="1000"
              placeholder="Ex. : mettez Spring Boot en avant, une lettre plus courte, un ton plus direct…" (keydown.control.enter)="talk()"></textarea></span></label>
            <span class="row wrap" style="gap: 8px">
              <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || !ask.trim()" (click)="talk()"><svg nrIcon="send"></svg>Envoyer à l’IA</button>
              <button class="btn btn-ghost btn-sm" type="button" (click)="talking.set(false)">Fermer</button>
            </span>
          }
        </section>
      }

      <div class="row wrap" style="gap: 8px">
        @if (i.applicationId && ['review', 'failed', 'planned'].includes(i.status) && !talking()) {
          @if (i.fit?.quality; as q) {
            @if (q.cv < 90 || q.letter < 90) {
              <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="polish()"><svg nrIcon="sparkle"></svg>{{ busy() === 'polish' ? 'Amélioration…' : 'Améliorer jusqu’à 90 %' }}</button>
            }
          }
          <button class="btn btn-secondary btn-sm" type="button" (click)="talking.set(true)"><svg nrIcon="message"></svg>Retravailler avec l’IA</button>
        }
        @if (i.type !== 'spontaneous' && i.applicationId && ['review', 'failed'].includes(i.status)) {
          <button class="btn btn-ghost btn-sm" type="button" [attr.aria-expanded]="asking()" (click)="asking.set(!asking())"><svg nrIcon="message"></svg>{{ asking() ? 'Fermer les questions' : 'Renforcer ma candidature' }}</button>
        }
        @if (i.status !== 'skipped' && i.applicationId) {
          <a class="btn btn-ghost btn-sm" [href]="files + '/cv.pdf'" target="_blank" rel="noopener"><svg nrIcon="file-text"></svg>Voir le CV</a>
          @if (i.letter) { <a class="btn btn-ghost btn-sm" [href]="files + '/letter.pdf'" target="_blank" rel="noopener"><svg nrIcon="letter"></svg>Voir la lettre</a> }
          @if (open() && changed() && i.channel === 'mail') { <span class="c11 c-sec">Enregistrez pour voir vos changements dans la lettre.</span> }
        }
      </div>

      <div class="row wrap" style="gap: 8px">
        @switch (i.status) {
          @case ('sending') { <span class="row b13 c-sec" style="gap: 8px"><span class="spin"></span>Envoi en cours…</span> }
          @case ('planned') {
            <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="act('hold')">@if (busy() === 'hold') { <span class="spin"></span> } @else { <svg nrIcon="undo"></svg> }Reprendre</button>
            <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="act('send')">@if (busy() === 'send') { <span class="spin"></span> } @else { <svg nrIcon="send"></svg> }Envoyer maintenant</button>
            <button class="btn btn-ghost btn-sm" type="button" (click)="show(!open())">{{ open() ? 'Fermer' : 'Lire' }}</button>
          }
          @case ('sent') {
            @if (i.applicationId) { <a class="btn btn-secondary btn-sm" [routerLink]="['/app/candidatures', i.applicationId]">Suivre la candidature</a> }
            @if (i.channel === 'mail') { <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="act('bounced')">L’e-mail est revenu</button> }
          }
          @case ('skipped') {}
          @default {
            @if (i.channel === 'mail') {
              <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy()" (click)="act('approve')">@if (busy() === 'approve') { <span class="spin"></span> } @else { <svg nrIcon="check"></svg> }Approuver</button>
              @if (open()) {
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy() || !changed()" (click)="save()">@if (busy() === 'save') { <span class="spin"></span> }Enregistrer</button>
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="act('send')">@if (busy() === 'send') { <span class="spin"></span> } @else { <svg nrIcon="send"></svg> }Envoyer maintenant</button>
                <button class="btn btn-ghost btn-sm" type="button" (click)="show(false)">Fermer</button>
              } @else {
                <button class="btn btn-secondary btn-sm" type="button" (click)="show(true)"><svg nrIcon="edit"></svg>Relire et modifier</button>
              }
            } @else {
              @if (i.url) { <a class="btn btn-primary btn-sm" [href]="i.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>{{ i.type === 'spontaneous' ? 'Postuler sur son site' : 'Ouvrir l’offre' }}</a> }
              <button class="btn btn-secondary btn-sm" type="button" (click)="copy()"><svg nrIcon="copy"></svg>Copier la lettre</button>
              <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="act('applied')"><svg nrIcon="check"></svg>J’ai postulé</button>
              <button class="btn btn-ghost btn-sm" type="button" (click)="show(!open())">{{ open() ? 'Fermer' : 'Lire la lettre' }}</button>
            }
            <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="act('skip')">Passer</button>
          }
        }
      </div>
    </article>
  `,
})
export class AutoItem {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  readonly item = input.required<Item>();
  readonly selectable = input(false);
  readonly selected = input(false);
  readonly select = output<boolean>();
  /** The application as the server keeps it now. */
  readonly saved = output<Item>();
  /** Something else may have changed (a refused sending): the page asks again. */
  readonly refresh = output<void>();

  protected readonly NOT_SENT = NOT_SENT;
  protected readonly fmtDay = fmtDay;
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly when = whenText;
  protected readonly slug = companySlug;
  protected readonly open = signal(false);
  /** The questions of this offer are read only when the person opens them. */
  protected readonly asking = signal(false);
  protected readonly stale = signal(false);
  protected readonly busy = signal<string | null>(null);
  protected edit = { to: '', subject: '', body: '', letter: '' };
  /** « Retravailler avec l’IA »: open, and the request being written. */
  protected readonly talking = signal(false);
  protected ask = '';
  protected readonly PARTS: Record<string, string> = { cv: 'CV refait', letter: 'Lettre et e-mail refaits', both: 'CV, lettre et e-mail refaits' };
  protected readonly IDEAS = ['Une lettre plus courte', 'Un ton plus direct', 'Mettez en avant ce que l’offre demande', 'Plus de mots-clés de l’offre dans le CV'];
  protected readonly pending = computed(() => ['review', 'failed', 'planned', 'sending'].includes(this.item().status));

  protected get files(): string {
    return `${API}/items/${this.item().id}`;
  }

  protected show(open: boolean): void {
    if (open) this.take(this.item());
    this.open.set(open);
  }

  private take(i: Item): void {
    this.edit = { to: i.to ?? '', subject: i.subject ?? '', body: i.body, letter: i.letter ?? '' };
  }

  protected changed(): boolean {
    const i = this.item();
    const e = this.edit;
    return e.to !== (i.to ?? '') || e.subject !== (i.subject ?? '') || e.body !== i.body || e.letter !== (i.letter ?? '');
  }

  protected save(): Promise<void> {
    return this.run('save', async () => {
      const i = await this.api.put<Item>(`${API}/items/${this.item().id}`, this.edit);
      this.take(i);
      this.saved.emit(i);
      this.toast.ok('Enregistré.');
    });
  }

  protected act(what: 'approve' | 'send' | 'hold' | 'bounced' | 'applied' | 'skip'): Promise<void> {
    return this.run(what, async () => {
      const edited = (what === 'approve' || what === 'send') && this.open() && this.item().status !== 'planned' && this.changed();
      try {
        const i = await this.api.post<Item>(`${API}/items/${this.item().id}/${what}`, edited ? this.edit : {});
        if (what !== 'hold') this.open.set(false);
        this.take(i);
        this.saved.emit(i);
        this.toast.ok(what === 'approve' ? `C’est prévu : départ ${i.sendAt ? whenText(i.sendAt) : 'bientôt'}.`
          : what === 'send' ? 'Candidature envoyée depuis votre Gmail.'
          : what === 'hold' ? 'L’e-mail ne partira pas. Il attend votre accord.'
          : what === 'bounced' ? 'C’est noté. Choisissez une autre adresse.'
          : what === 'applied' ? 'C’est noté dans vos candidatures.' : 'Offre passée.');
      } catch (e) {
        this.toast.error(messageOf(e));
        this.refresh.emit();
      }
    });
  }

  /** The person found where to write: the offer becomes a mail, which waits for their yes. */
  protected address(email: string): Promise<void> {
    return this.run('address', async () => {
      const i = await this.api.post<Item>(`${API}/items/${this.item().id}/address`, { email });
      this.take(i);
      this.saved.emit(i);
      this.toast.ok('L’e-mail est prêt. Relisez-le, puis approuvez.');
    });
  }

  /** The CV, the letter and the mail again, with what the answers added to the profile. */
  protected remake(): Promise<void> {
    return this.run('remake', async () => {
      const i = await this.api.post<Item>(`${API}/items/${this.item().id}/remake`);
      this.take(i);
      this.stale.set(false);
      this.saved.emit(i);
      this.toast.ok('La candidature est refaite. Relisez-la.');
    });
  }

  /** The person's request: the AI makes the application again, which then waits for their yes. */
  protected talk(): Promise<void> {
    const text = this.ask.trim();
    if (!text) return Promise.resolve();
    return this.run('talk', async () => {
      const i = await this.api.post<Item>(`${API}/items/${this.item().id}/talk`, { text });
      this.ask = '';
      this.take(i);
      this.saved.emit(i);
      this.toast.ok('C’est refait. Relisez, puis approuvez.');
    });
  }

  /** « C’est vrai pour moi »: the word joins the person's skills and is no longer marked. */
  protected confirm(word: string): Promise<void> {
    return this.run('confirm', async () => {
      const i = await this.api.post<Item>(`${API}/items/${this.item().id}/confirm`, { word });
      this.take(i);
      this.saved.emit(i);
      this.toast.ok('C’est noté dans vos compétences. Ce mot ne sera plus signalé.');
    });
  }

  /** « Améliorer jusqu’à 90 % »: the CV and the letter are made again, the best version stays. */
  protected polish(): Promise<void> {
    return this.run('polish', async () => {
      const i = await this.api.post<Item>(`${API}/items/${this.item().id}/polish`, {});
      this.take(i);
      this.saved.emit(i);
      const q = i.fit?.quality;
      this.toast.ok(q && q.cv >= 90 && q.letter >= 90 ? 'Le CV et la lettre sont à 90 % ou plus. Relisez, puis approuvez.'
        : 'C’est la meilleure version trouvée. Relisez, puis approuvez.');
    });
  }

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.item().body);
      this.toast.ok('Lettre copiée.');
    } catch {
      this.show(true);
      this.toast.error('La copie n’a pas marché. Sélectionnez le texte de la lettre.');
    }
  }

  private async run(name: string, work: () => Promise<void>): Promise<void> {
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
