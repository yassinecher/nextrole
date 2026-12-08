import { Component } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { fmtDateTime, fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Lang } from '../career/model';
import { ApplicationBase } from './base';
import { Detail, fromLocal, localInput, NEXT_KINDS, NextKind } from './model';

/** S33: a follow-up message drafted by the AI without the name, signed here; the candidate sends it. */
@Component({
  selector: 'nr-follow-up',
  imports: [FormsModule, RouterLink, Icon],
  styleUrl: '../../../design/boards/S33-follow-up.css',
  template: `
    <main class="main">
      @if (missing()) {
        <div class="card"><h1 class="h22">Candidature introuvable</h1>
          <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="arrow-left"></svg>Mes candidatures</a></div>
      } @else if (app(); as a) {
        <div class="crumb"><a [routerLink]="['/app/candidatures', a.id]"><svg nrIcon="arrow-left" class="ic-12"></svg> Candidature {{ a.title }}</a></div>
        <div class="ph"><div class="hd"><h1 class="d28">Relancer {{ a.company || a.title }}</h1>
          <p class="b13 c-sec">{{ a.title }}@if (a.sentAt) { · envoyée le {{ fmtDay(a.sentAt) }} }</p></div></div>

        <div class="cols" style="align-items: flex-start">
          <div class="mc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
            <section class="card" aria-labelledby="h-draft">
              <h2 class="h16" id="h-draft">Le message</h2>
              <div class="row wrap" style="gap: 12px; align-items: flex-end">
                <label class="field"><span class="lbl">Ton</span>
                  <span class="seg" role="group" aria-label="Ton">
                    <button type="button" [class.is-active]="tone === 'courteous'" (click)="tone = 'courteous'">Courtois</button>
                    <button type="button" [class.is-active]="tone === 'direct'" (click)="tone = 'direct'">Plus direct</button></span></label>
                <label class="field"><span class="lbl">Langue</span>
                  <span class="seg" role="group" aria-label="Langue">
                    <button type="button" [class.is-active]="lang === 'fr'" (click)="lang = 'fr'">Français</button>
                    <button type="button" [class.is-active]="lang === 'en'" (click)="lang = 'en'">English</button></span></label>
                <label class="field"><span class="lbl">Longueur</span>
                  <span class="seg" role="group" aria-label="Longueur">
                    <button type="button" [class.is-active]="length === 'short'" (click)="length = 'short'">Court</button>
                    <button type="button" [class.is-active]="length === 'long'" (click)="length = 'long'">Plus détaillé</button></span></label>
                <button class="btn btn-primary" type="button" [disabled]="!!busy() || a.cvVersion === null" (click)="draft()">
                  @if (busy() === 'draft') { <span class="spin"></span>Rédaction… } @else { <svg nrIcon="sparkle"></svg>{{ a.followUp ? 'Reformuler' : 'Rédiger' }} }</button>
              </div>
              @if (a.followUp) {
                <div class="mail">
                  <label class="field"><span class="lbl">À</span><span class="input"><input type="email" [(ngModel)]="to" name="to" placeholder="adresse du recruteur"></span>
                    @if (a.contactEmail) { <span class="c11 c-sec">Adresse lue dans l’offre</span> }</label>
                  <label class="field"><span class="lbl">Objet</span><span class="input"><input [(ngModel)]="subject" name="subject" maxlength="200"></span></label>
                  <label class="field"><span class="lbl">Message</span><span class="input area"><textarea rows="11" [(ngModel)]="body" name="body" maxlength="4000"></textarea></span></label>
                </div>
                <p class="c11 c-sec">Votre nom et votre numéro sont ajoutés ici, après la rédaction : ils ne sont jamais envoyés à l’IA.</p>
                <div class="row wrap" style="gap: 8px">
                  <button class="btn btn-secondary" type="button" (click)="copy()"><svg nrIcon="copy"></svg>Copier le message</button>
                  <a class="btn btn-secondary" [href]="mailto()"><svg nrIcon="mail"></svg>Ouvrir dans ma messagerie</a>
                </div>
              } @else if (a.cvVersion === null) {
                <p class="callout warn" role="note">Créez d’abord votre CV dans <a routerLink="/app/profil/cv">Profil et CV</a>.</p>
              }
              <p class="callout brand" role="note"><svg nrIcon="shield"></svg>nextrole n’envoie rien à votre place. Copiez le message ou ouvrez votre messagerie, puis envoyez-le vous-même.</p>
            </section>

            <section class="card" aria-labelledby="h-after">
              <h2 class="h16" id="h-after">Après l’envoi</h2>
              <div class="grid2" style="gap: 12px">
                <label class="field"><span class="lbl">Prochaine étape</span>
                  <span class="sel"><select [(ngModel)]="nextKind" name="nextKind">
                    @for (k of kinds; track k.v) { <option [value]="k.v">{{ k.label }}</option> }
                  </select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                <label class="field"><span class="lbl">Date</span><span class="input"><input type="date" [(ngModel)]="nextAt" name="nextAt"></span></label>
              </div>
              <p class="c11 c-sec">Date proposée une semaine après la relance, si vous n’avez pas de réponse. Vous pouvez la changer.</p>
              <button class="btn btn-primary" type="button" style="align-self: flex-start" [disabled]="!!busy()" (click)="done()"><svg nrIcon="check"></svg>J’ai relancé</button>
            </section>
          </div>

          <aside class="sc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
            <section class="card" aria-labelledby="h-hist">
              <h2 class="h16" id="h-hist">Historique</h2>
              <div class="tl">
                @for (e of a.events; track e.id) {
                  <div class="it"><span class="ax"><i></i></span><div class="tx"><b class="t13">{{ e.text }}</b><br><span class="c11 c-sec">{{ fmtDateTime(e.at) }}</span></div></div>
                }
              </div>
            </section>
            <section class="card" aria-labelledby="h-tips">
              <h2 class="h16" id="h-tips">Une bonne relance</h2>
              <p class="tip b13"><svg nrIcon="check" class="ic-12"></svg>Courte : trois ou quatre phrases.</p>
              <p class="tip b13"><svg nrIcon="check" class="ic-12"></svg>Rappelez le poste et la date d’envoi.</p>
              <p class="tip b13"><svg nrIcon="check" class="ic-12"></svg>Ajoutez un fait utile pour le poste, sans recopier la lettre.</p>
              <p class="tip b13"><svg nrIcon="check" class="ic-12"></svg>Sans réponse une semaine après, un appel suffit.</p>
            </section>
          </aside>
        </div>
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class FollowUpPage extends ApplicationBase {
  protected readonly fmtDay = fmtDay;
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly kinds = NEXT_KINDS;
  protected tone: 'courteous' | 'direct' = 'courteous';
  protected length: 'short' | 'long' = 'short';
  protected lang: Lang = 'fr';
  protected to = '';
  protected subject = '';
  protected body = '';
  protected nextKind: NextKind = 'follow_phone';
  protected nextAt = localInput(new Date(Date.now() + 7 * 86400000).toISOString());

  protected override loaded(a: Detail): void {
    const f = a.followUp;
    this.lang = f?.lang ?? a.language;
    if (f) {
      this.tone = f.tone;
      this.length = f.length;
      this.to = f.to ?? '';
      this.subject = f.subject;
      this.body = f.body;
    } else {
      this.to = a.contactEmail ?? '';
    }
  }

  protected draft(): void {
    void this.run('draft', () => this.api.post<Detail>(this.url('/follow-up'), { tone: this.tone, length: this.length, lang: this.lang }),
      'Message rédigé : relisez-le');
  }

  protected mailto(): string {
    return `mailto:${encodeURIComponent(this.to.trim())}?subject=${encodeURIComponent(this.subject)}&body=${encodeURIComponent(this.body)}`;
  }

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(`${this.subject}\n\n${this.body}`);
      this.toast.ok('Message copié');
    } catch {
      this.toast.error('La copie a échoué : sélectionnez le texte à la main.');
    }
  }

  protected done(): void {
    void this.run('done', () => this.api.post<Detail>(this.url('/follow-up/done'), { nextKind: this.nextKind, nextAt: fromLocal(this.nextAt) }),
      'Relance notée');
  }
}
