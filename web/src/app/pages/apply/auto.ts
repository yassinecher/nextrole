import { NgTemplateOutlet } from '@angular/common';
import { Component, OnDestroy, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDateTime, fmtDay, fmtTime, plural, tunisDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';

interface Settings {
  enabled: boolean; mode: 'review' | 'auto'; perDay: number; hour: number; zone: 'tunisia' | 'all'; withoutEmail: boolean;
  keywords: string[]; cities: string[]; contracts: string[]; lang: 'offer' | 'fr' | 'en';
}
interface Result { status: 'done' | 'stopped'; reason?: string; at?: string; offers?: number; review?: number; site?: number; sent?: number; failed?: number }
interface AutoView {
  settings: Settings; cvPdf: { name: string; size: number; at: string } | null;
  gmail: { available: boolean; connected: boolean; broken: boolean; sentToday: number; dailyLimit: number };
  missing: ('gmail' | 'cv' | 'cv_pdf' | 'keywords')[]; running: boolean; lastRunAt: string | null; lastResult: Result | null;
  nextRunAt: string | null; waiting: number; suggested: { keywords: string[]; cities: string[] };
}
interface Item {
  id: string; jobId: string | null; applicationId: string | null; channel: 'mail' | 'site'; title: string; company: string;
  url: string | null; to: string | null; subject: string | null; body: string; checkWords: string[];
  status: 'review' | 'sending' | 'sent' | 'skipped' | 'failed'; error: string | null; createdAt: string; sentAt: string | null;
}
interface Gmail { available: boolean; connected: boolean; email: string | null; connectedAt: string | null; broken: boolean; sentToday: number; dailyLimit: number }

const CONTRACTS = [
  { v: 'cdi', label: 'CDI' }, { v: 'cdd', label: 'CDD' }, { v: 'sivp', label: 'SIVP' }, { v: 'stage', label: 'Stage' }, { v: 'freelance', label: 'Freelance' },
];

/** Back from Google's page (?gmail=…): what happened, and what to do. */
const BACK: Record<string, string> = {
  gmail_cancelled: 'Gmail n’est pas connecté : vous avez quitté la page de Google.',
  gmail_scope: 'Cochez « Envoyer des e-mails en votre nom » sur la page de Google, puis réessayez.',
  gmail_state: 'La demande a expiré. Réessayez.',
  gmail_signed_out: 'Votre session nextrole était fermée. Réessayez.',
  gmail_unavailable: 'La connexion Gmail n’est pas encore ouverte sur nextrole.',
  rate_limited: 'Trop d’essais. Réessayez dans 15 minutes.',
};

const STOPPED: Record<string, string> = {
  gmail_not_connected: 'Gmail n’était pas connecté.',
  gmail_reconnect: 'Google a fermé l’accès à votre Gmail. Reconnectez-le.',
  gmail_daily_limit: 'La limite d’e-mails du jour est atteinte.',
  gmail_google_limit: 'Gmail limite vos envois pour l’instant.',
  gmail_not_open: 'L’envoi par Gmail n’est pas encore ouvert sur nextrole.',
  quota_reached: 'Votre limite d’IA est atteinte pour l’instant.',
  no_cv: 'Votre CV n’est pas encore créé.',
  cv_pdf: 'Votre CV en PDF manque.',
  keywords: 'Écrivez au moins un métier.',
  day_full: 'Le nombre du jour est déjà atteint.',
  rate_limited: 'Trop de lettres en une heure. Réessayez plus tard.',
  error: 'La recherche s’est arrêtée. Relancez-la.',
};

const NOT_SENT: Record<string, string> = {
  check_address: 'Vérifiez l’adresse : elle vient du texte de l’offre.',
  bad_address: 'Cette adresse n’est pas valide. Corrigez-la.',
  gmail_rejected: 'Gmail a refusé ce message. Relisez-le, puis réessayez.',
  gmail_not_connected: 'Pas envoyé : Gmail n’était pas connecté.',
  gmail_reconnect: 'Pas envoyé : reconnectez Gmail.',
  gmail_daily_limit: 'Pas envoyé : la limite du jour était atteinte.',
  gmail_google_limit: 'Pas envoyé : Gmail limitait vos envois.',
  gmail_not_open: 'Pas envoyé : l’envoi par Gmail n’est pas encore ouvert sur nextrole.',
  gmail_unavailable: 'Envoi non confirmé. Regardez vos messages envoyés dans Gmail avant de recommencer.',
  unconfirmed: 'Envoi non confirmé. Regardez vos messages envoyés dans Gmail avant de recommencer.',
};

/**
 * « Candidatures automatiques »: connect Gmail, add the CV as a PDF, say what to look for; then, every day, the offers that fit
 * wait here with their letter. Each mail is read before it leaves, unless the person chose « Envoi automatique ».
 */
@Component({
  selector: 'nr-auto-apply',
  imports: [FormsModule, NgTemplateOutlet, RouterLink, Icon, Confirm],
  styles: `
    .step-h { display: flex; align-items: center; gap: 10px; }
    .step-h .n { flex: none; width: 24px; height: 24px; border-radius: 50%; display: grid; place-items: center; background: var(--bg-muted); font: 600 12px/1 var(--font); color: var(--text-secondary); }
    .step-h .n.ok { background: var(--bg-success); color: var(--text-brand); }
    .step-h .h16 { flex: 1; min-width: 0; }
    .file { display: flex; gap: 10px; align-items: center; padding: 10px 12px; border: 1px solid var(--border-default); border-radius: var(--r-md); min-width: 0; }
    .file .nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .chips { display: flex; flex-wrap: wrap; gap: 6px; }
    .opt { display: flex; gap: 10px; align-items: flex-start; padding: 12px; border: 1px solid var(--border-default); border-radius: var(--r-md); cursor: pointer; }
    .opt.on { border-color: var(--border-focus); background: var(--bg-brand-soft); }
    .opt input { margin: 2px 0 0; width: 16px; height: 16px; flex: none; accent-color: var(--bg-brand-emphasis); }
    .opt b { display: block; font: 600 13px/18px var(--font); }
    .it-h { display: flex; gap: 12px; align-items: flex-start; justify-content: space-between; flex-wrap: wrap; }
    .it-h > div { min-width: 0; flex: 1 1 260px; }
    .letter { white-space: pre-wrap; overflow-wrap: anywhere; margin: 0; padding: 12px 14px; max-height: 260px; overflow: auto; border-radius: var(--r-md); background: var(--bg-subtle); font: 400 13px/20px var(--font); }
    .done { display: flex; gap: 12px; align-items: center; padding: 10px 0; border-top: 1px solid var(--border-default); }
    .done:first-of-type { border-top: 0; }
    .done > div { flex: 1; min-width: 0; }
    .status { flex-direction: row; align-items: center; justify-content: space-between; flex-wrap: wrap; }
    .status > div { flex: 1 1 280px; min-width: 0; }
  `,
  template: `
    <main class="main">
      <div class="crumb"><a routerLink="/app/candidatures"><svg nrIcon="arrow-left" class="ic-12"></svg> Mes candidatures</a></div>
      <div class="ph"><div class="hd">
        <h1 class="d28">Candidatures automatiques</h1>
        <p class="b13 c-sec">Chaque jour, nextrole choisit des offres pour vous et écrit la lettre. L’e-mail part de votre Gmail, avec votre CV.</p>
      </div></div>

      @if (notice(); as n) {
        <p class="callout" [class.brand]="n.ok" [class.warn]="!n.ok" role="status"><svg [nrIcon]="n.ok ? 'check' : 'info'"></svg>{{ n.text }}</p>
      }

      @if (view(); as v) {
        <div class="cols">
          <div class="mc">
            @if (setup()) {
              <ng-container [ngTemplateOutlet]="gmailCard" />
              <ng-container [ngTemplateOutlet]="cvCard" />
              <ng-container [ngTemplateOutlet]="searchCard" />
            } @else {
              <section class="card status" aria-label="État">
                <div>
                  <b class="t14">
                    @if (v.running) { Recherche en cours… }
                    @else if (!v.settings.enabled) { La recherche du jour est arrêtée }
                    @else if (v.missing.length) { En pause : {{ missingText() }} }
                    @else { Prochaine recherche : {{ nextText() }} }
                  </b>
                  <p class="c11 c-sec" style="margin: 2px 0 0" aria-live="polite">{{ v.running ? 'Les lettres arrivent ici une par une.' : resultText() }}</p>
                </div>
                <div class="row wrap" style="flex: 0 0 auto; gap: 8px">
                  <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy() || v.running" (click)="toggle(v)">
                    <svg [nrIcon]="v.settings.enabled ? 'pause' : 'play'"></svg>{{ v.settings.enabled ? 'Arrêter' : 'Activer' }}</button>
                  <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy() || v.running || v.missing.length > 0" (click)="run()">
                    @if (v.running) { <span class="spin"></span>En cours… } @else { <svg nrIcon="search"></svg>Lancer maintenant }</button>
                </div>
              </section>

              <section class="card" aria-labelledby="h-todo" style="gap: 16px">
                <h2 class="h16" id="h-todo">À faire @if (todo().length) { <span class="badge bd-a">{{ todo().length }}</span> }</h2>
                @for (i of todo(); track i.id; let first = $first) {
                  @if (!first) { <hr class="divider" /> }
                  <article style="display: flex; flex-direction: column; gap: 12px; min-width: 0" [attr.aria-label]="i.title">
                    <div class="it-h">
                      <div><b class="t14">{{ i.title }}</b><br><span class="c11 c-sec">{{ i.company || 'Entreprise non précisée' }} · {{ fmtDay(i.createdAt) }}</span></div>
                      <span class="badge" [class.bd-s]="i.channel === 'mail'" [class.bd-n]="i.channel === 'site'">{{ i.channel === 'mail' ? 'Par e-mail' : 'Sur le site de l’offre' }}</span>
                    </div>
                    @if (i.error && i.status !== 'sending') {
                      <p class="callout" [class.danger]="i.status === 'failed'" [class.warn]="i.status !== 'failed'" role="note"><svg nrIcon="info"></svg>{{ NOT_SENT[i.error] ?? 'L’e-mail n’est pas parti. Réessayez.' }}</p>
                    }
                    @if (i.checkWords.length) {
                      <p class="callout warn" role="note"><svg nrIcon="eye"></svg><span>À vérifier, votre CV ne le dit pas : <b>{{ i.checkWords.join(', ') }}</b></span></p>
                    }
                    @if (open() === i.id) {
                      @if (i.channel === 'mail') {
                        <label class="field"><span class="lbl">À</span><span class="input"><input type="email" [(ngModel)]="edit.to" [name]="'to' + i.id" maxlength="254" /></span></label>
                        <label class="field"><span class="lbl">Objet</span><span class="input"><input type="text" [(ngModel)]="edit.subject" [name]="'s' + i.id" maxlength="200" /></span></label>
                        <label class="field"><span class="lbl">Message</span><span class="input area"><textarea rows="12" [(ngModel)]="edit.body" [name]="'b' + i.id" maxlength="8000"></textarea></span>
                          <span class="hint">Pièce jointe : {{ v.cvPdf?.name ?? 'aucun CV' }}</span></label>
                      } @else {
                        <p class="letter">{{ i.body }}</p>
                      }
                    }
                    <div class="row wrap" style="gap: 8px">
                      @if (i.status === 'sending') {
                        <span class="row b13 c-sec" style="gap: 8px"><span class="spin"></span>Envoi en cours…</span>
                      } @else if (i.channel === 'mail') {
                        @if (open() === i.id) {
                          <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy()" (click)="send(i)">
                            @if (busy() === i.id) { <span class="spin"></span>Envoi… } @else { <svg nrIcon="send"></svg>Envoyer depuis mon Gmail }</button>
                          <button class="btn btn-ghost btn-sm" type="button" (click)="open.set(null)">Fermer</button>
                        } @else {
                          <button class="btn btn-primary btn-sm" type="button" (click)="read(i)"><svg nrIcon="mail"></svg>Relire et envoyer</button>
                        }
                      } @else {
                        @if (i.url) { <a class="btn btn-primary btn-sm" [href]="i.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Ouvrir l’offre</a> }
                        <button class="btn btn-secondary btn-sm" type="button" (click)="copy(i)"><svg nrIcon="copy"></svg>Copier la lettre</button>
                        <button class="btn btn-secondary btn-sm" type="button" [disabled]="!!busy()" (click)="decide(i, 'applied')"><svg nrIcon="check"></svg>J’ai postulé</button>
                        <button class="btn btn-ghost btn-sm" type="button" (click)="open.set(open() === i.id ? null : i.id)">{{ open() === i.id ? 'Fermer' : 'Lire la lettre' }}</button>
                      }
                      @if (i.status !== 'sending') {
                        <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="decide(i, 'skip')">Passer</button>
                        @if (i.applicationId) { <a class="btn btn-ghost btn-sm" [routerLink]="['/app/candidatures', i.applicationId]">Voir la candidature</a> }
                      }
                    </div>
                  </article>
                } @empty {
                  <p class="b13 c-sec" style="margin: 0">{{ v.running ? 'Les premières offres arrivent dans un instant.' : 'Rien à faire pour le moment. Les prochaines offres arrivent ici.' }}</p>
                }
              </section>

              @if (past().length) {
                <section class="card" aria-labelledby="h-past">
                  <h2 class="h16" id="h-past">Déjà traitées</h2>
                  <div>
                    @for (i of past(); track i.id) {
                      <div class="done">
                        <div><b class="t13">{{ i.title }}</b><br><span class="c11 c-sec">{{ i.status === 'sent' && i.to ? (i.company ? i.company + ' · ' : '') + i.to : i.company }}</span></div>
                        <span class="c11 c-sec">{{ fmtDay(i.sentAt ?? i.createdAt) }}</span>
                        <span class="badge" [class.bd-s]="i.status === 'sent'" [class.bd-n]="i.status === 'skipped'">{{ i.status === 'skipped' ? 'Passée' : i.channel === 'mail' ? 'Envoyée' : 'Postulée' }}</span>
                      </div>
                    }
                  </div>
                </section>
              }
            }
          </div>

          <aside class="sc">
            @if (setup()) {
              <section class="card" aria-labelledby="h-how">
                <h2 class="h16" id="h-how">Comment ça marche</h2>
                <span class="li b13"><svg nrIcon="search"></svg>Chaque jour, des offres récentes qui vont avec votre CV.</span>
                <span class="li b13"><svg nrIcon="sparkle"></svg>Une lettre pour chaque offre, tirée de votre CV.</span>
                <span class="li b13"><svg nrIcon="mail"></svg>Vous relisez, puis l’e-mail part de votre Gmail.</span>
                <span class="li b13"><svg nrIcon="external"></svg>Pas d’adresse dans l’offre ? La lettre est prête, vous postulez sur le site.</span>
              </section>
              <section class="card" aria-labelledby="h-safe">
                <h2 class="h16" id="h-safe">Votre Gmail reste à vous</h2>
                <span class="li b13"><svg nrIcon="shield"></svg>nextrole peut seulement envoyer. Il ne lit aucun message.</span>
                <span class="li b13"><svg nrIcon="shield"></svg>Une entreprise reçoit une seule candidature par mois.</span>
                <span class="li b13"><svg nrIcon="shield"></svg>Vous arrêtez quand vous voulez.</span>
                <a class="c11" routerLink="/confidentialite">Lire la page Confidentialité</a>
              </section>
            } @else {
              <ng-container [ngTemplateOutlet]="searchCard" />
              <ng-container [ngTemplateOutlet]="gmailCard" />
              <ng-container [ngTemplateOutlet]="cvCard" />
            }
          </aside>
        </div>

        <ng-template #gmailCard>
          <section class="card" aria-labelledby="h-gmail">
            <div class="step-h">@if (setup()) { <span class="n" [class.ok]="!v.missing.includes('gmail')" aria-hidden="true">@if (v.missing.includes('gmail')) { 1 } @else { <svg nrIcon="check" class="ic-12"></svg> }</span> }
              <h2 class="h16" id="h-gmail">Votre Gmail</h2>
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
              <p class="c11 c-sec" style="margin: 0">Sur la page de Google, cochez « Envoyer des e-mails en votre nom ».</p>
              <div><button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="connect()">@if (busy() === 'connect') { <span class="spin"></span>Ouverture… } @else { <svg nrIcon="mail"></svg>{{ v.gmail.broken ? 'Reconnecter Gmail' : 'Connecter Gmail' }} }</button></div>
            }
          </section>
        </ng-template>

        <ng-template #cvCard>
          <section class="card" aria-labelledby="h-cv">
            <div class="step-h">@if (setup()) { <span class="n" [class.ok]="!v.missing.includes('cv_pdf') && !v.missing.includes('cv')" aria-hidden="true">@if (v.missing.includes('cv_pdf') || v.missing.includes('cv')) { 2 } @else { <svg nrIcon="check" class="ic-12"></svg> }</span> }
              <h2 class="h16" id="h-cv">Votre CV en PDF</h2></div>
            @if (v.missing.includes('cv')) {
              <p class="callout warn" role="note" style="margin: 0"><svg nrIcon="info"></svg><span>La lettre est tirée de votre CV nextrole. <a routerLink="/app/profil/cv">Créez d’abord votre CV</a>.</span></p>
            }
            @if (v.cvPdf; as f) {
              <div class="file"><svg nrIcon="file-text"></svg><span class="nm b13" [title]="f.name">{{ f.name }}</span><span class="c11 c-sec">{{ ko(f.size) }}</span></div>
              <p class="c11 c-sec" style="margin: 0">Ajouté le {{ fmtDay(f.at) }}. Il part avec chaque e-mail.</p>
            } @else {
              <p class="b13" style="margin: 0">Ce fichier part avec chaque e-mail. <a href="/cv/imprimer?langue=fr" target="_blank" rel="noopener">Ouvrez votre CV</a>, enregistrez-le en PDF, puis ajoutez-le ici.</p>
            }
            <div class="row wrap" style="gap: 8px">
              <label class="btn btn-sm" [class.btn-primary]="!v.cvPdf" [class.btn-secondary]="!!v.cvPdf" [class.is-disabled]="busy() === 'cv'">
                @if (busy() === 'cv') { <span class="spin"></span>Envoi… } @else { <svg nrIcon="upload"></svg>{{ v.cvPdf ? 'Remplacer' : 'Ajouter mon PDF' }} }
                <input class="sr-only" type="file" accept="application/pdf,.pdf" [disabled]="!!busy()" (change)="upload($event)" /></label>
              @if (v.cvPdf) {
                <a class="btn btn-ghost btn-sm" href="/api/career/auto-apply/cv" download>Télécharger</a>
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="removeCv()">Retirer</button>
              }
            </div>
            <span class="hint">PDF, 2 Mo au plus.</span>
          </section>
        </ng-template>

        <ng-template #searchCard>
          <section class="card" aria-labelledby="h-search">
            <div class="step-h">@if (setup()) { <span class="n" [class.ok]="!v.missing.includes('keywords')" aria-hidden="true">@if (v.missing.includes('keywords')) { 3 } @else { <svg nrIcon="check" class="ic-12"></svg> }</span> }
              <h2 class="h16" id="h-search">Ce que vous cherchez</h2></div>
            <form (ngSubmit)="save(v)" style="display: flex; flex-direction: column; gap: 16px">
              <label class="field"><span class="lbl">Métiers</span>
                <span class="input"><input type="text" name="kw" [(ngModel)]="typedKeyword" maxlength="60" placeholder="Développeur Java" (keydown.enter)="$event.preventDefault(); add('keywords')" (blur)="add('keywords')" /></span>
                <span class="hint">Appuyez sur Entrée après chaque métier. 8 au plus.</span></label>
              @if (form.keywords.length) {
                <div class="chips">@for (k of form.keywords; track k) { <span class="chip">{{ k }}<button type="button" [attr.aria-label]="'Retirer ' + k" (click)="drop('keywords', k)"><svg nrIcon="x" class="ic-12"></svg></button></span> }</div>
              }
              <label class="field"><span class="lbl">Villes</span>
                <span class="input"><input type="text" name="city" [(ngModel)]="typedCity" maxlength="60" placeholder="Tunis" (keydown.enter)="$event.preventDefault(); add('cities')" (blur)="add('cities')" /></span>
                <span class="hint">Vide : toutes les villes. Écrivez « télétravail » pour le travail à distance.</span></label>
              @if (form.cities.length) {
                <div class="chips">@for (c of form.cities; track c) { <span class="chip">{{ c }}<button type="button" [attr.aria-label]="'Retirer ' + c" (click)="drop('cities', c)"><svg nrIcon="x" class="ic-12"></svg></button></span> }</div>
              }
              <fieldset class="field"><legend class="lbl" style="margin-bottom: 6px">Contrats</legend>
                <span class="row wrap" style="gap: 8px 14px">
                  @for (c of contracts; track c.v) { <label class="check"><input type="checkbox" [checked]="form.contracts.includes(c.v)" (change)="contract(c.v)" /> {{ c.label }}</label> }
                </span><span class="hint">Rien de coché : tous les contrats.</span></fieldset>
              <div class="grid2" style="gap: 12px">
                <label class="field"><span class="lbl">Pays</span><span class="sel"><select name="zone" [(ngModel)]="form.zone"><option value="tunisia">Tunisie</option><option value="all">Tous les pays</option></select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                <label class="field"><span class="lbl">Langue</span><span class="sel"><select name="lang" [(ngModel)]="form.lang"><option value="offer">De l’offre</option><option value="fr">Français</option><option value="en">Anglais</option></select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                <label class="field"><span class="lbl">Offres par jour</span><span class="sel"><select name="perDay" [(ngModel)]="form.perDay">@for (n of perDay; track n) { <option [ngValue]="n">{{ n }}</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                <label class="field"><span class="lbl">Heure</span><span class="sel"><select name="hour" [(ngModel)]="form.hour">@for (h of hours; track h) { <option [ngValue]="h">{{ h }} h</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
              </div>
              <label class="check"><input type="checkbox" name="without" [(ngModel)]="form.withoutEmail" /> Préparer aussi les offres sans adresse e-mail</label>
              <fieldset class="field" style="gap: 8px"><legend class="lbl" style="margin-bottom: 6px">Envoi des e-mails</legend>
                <label class="opt" [class.on]="form.mode === 'review'"><input type="radio" name="mode" value="review" [(ngModel)]="form.mode" /><span><b>Je relis avant l’envoi</b><span class="c11 c-sec">Chaque e-mail vous attend.</span></span></label>
                <label class="opt" [class.on]="form.mode === 'auto'"><input type="radio" name="mode" value="auto" [(ngModel)]="form.mode" /><span><b>Envoi automatique</b><span class="c11 c-sec">Les e-mails partent seuls. En cas de doute, ils vous attendent.</span></span></label>
              </fieldset>
              <div class="row wrap" style="gap: 8px">
                @if (setup()) {
                  <button class="btn btn-primary" type="submit" [disabled]="!!busy()">@if (busy() === 'save') { <span class="spin"></span>Enregistrement… } @else { {{ canStart() ? 'Enregistrer et activer' : 'Enregistrer' }} }</button>
                } @else {
                  <button class="btn btn-primary" type="submit" [disabled]="!!busy()">@if (busy() === 'save') { <span class="spin"></span>Enregistrement… } @else { Enregistrer }</button>
                }
              </div>
              @if (setup() && missingText() && !canStart()) { <span class="hint">Il reste : {{ missingText() }}.</span> }
            </form>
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

  protected readonly fmtDay = fmtDay;
  protected readonly NOT_SENT = NOT_SENT;
  protected readonly contracts = CONTRACTS;
  protected readonly perDay = Array.from({ length: 10 }, (_, i) => i + 1);
  protected readonly hours = Array.from({ length: 15 }, (_, i) => i + 7);

  protected readonly view = signal<AutoView | null>(null);
  protected readonly items = signal<Item[]>([]);
  protected readonly gmail = signal<Gmail | null>(null);
  protected readonly error = signal('');
  protected readonly notice = signal<{ ok: boolean; text: string } | null>(null);
  protected readonly busy = signal<string | null>(null);
  protected readonly open = signal<string | null>(null);
  protected readonly ask = signal<Ask | null>(null);

  protected readonly todo = computed(() => this.items().filter((i) => i.status === 'review' || i.status === 'failed' || i.status === 'sending'));
  protected readonly past = computed(() => this.items().filter((i) => i.status === 'sent' || i.status === 'skipped'));
  /** The first visit: the three steps come first, until everything is there. */
  protected readonly setup = computed(() => {
    const v = this.view();
    return !!v && !v.settings.enabled && !v.lastRunAt && !this.items().length;
  });

  protected form: Settings = { enabled: false, mode: 'review', perDay: 3, hour: 9, zone: 'tunisia', withoutEmail: true, keywords: [], cities: [], contracts: [], lang: 'offer' };
  protected typedKeyword = '';
  protected typedCity = '';
  protected edit = { to: '', subject: '', body: '' };
  private timer: ReturnType<typeof setInterval> | null = null;

  constructor() {
    const back = this.route.snapshot.queryParamMap.get('gmail');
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
      const [view, items] = await Promise.all([this.api.get<AutoView>('/api/career/auto-apply'), this.api.get<Item[]>('/api/career/auto-apply/items')]);
      this.items.set(items);
      this.show(view, true);
      this.api.get<Gmail>('/api/account/gmail').then((g) => this.gmail.set(g), () => undefined);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  /** fresh: the form takes what the server keeps (or, the first time, what the profile says). */
  private show(view: AutoView, fresh = false): void {
    this.view.set(view);
    if (fresh) {
      const s = view.settings;
      this.form = {
        ...s,
        keywords: s.keywords.length ? [...s.keywords] : [...view.suggested.keywords],
        cities: s.keywords.length || s.cities.length ? [...s.cities] : [...view.suggested.cities],
        contracts: [...s.contracts],
      };
    }
    this.follow(view.running);
  }

  /** While a run is on, the page asks every 4 seconds. */
  private follow(on: boolean): void {
    if (on && !this.timer) {
      this.timer = setInterval(() => void this.refresh(), 4000);
    } else if (!on && this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  private async refresh(): Promise<void> {
    try {
      const [view, items] = await Promise.all([this.api.get<AutoView>('/api/career/auto-apply'), this.api.get<Item[]>('/api/career/auto-apply/items')]);
      this.items.set(items);
      this.show(view);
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

  // ---------------------------------------------------------------- Gmail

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

  // ---------------------------------------------------------------- the CV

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
      this.show(await this.api.post<AutoView>('/api/career/auto-apply/cv', data));
      this.toast.ok('CV ajouté.');
    });
  }

  protected removeCv(): void {
    this.ask.set({
      title: 'Retirer ce CV ?', text: 'La recherche du jour s’arrête jusqu’à ce que vous ajoutiez un autre PDF.', confirm: 'Retirer', danger: true,
      run: async () => this.show(await this.api.delete<AutoView>('/api/career/auto-apply/cv')),
    });
  }

  // ---------------------------------------------------------------- the search

  protected add(list: 'keywords' | 'cities'): void {
    const typed = (list === 'keywords' ? this.typedKeyword : this.typedCity).split(',').map((w) => w.trim()).filter((w) => w.length >= 2);
    const have = new Set(this.form[list].map((w) => w.toLowerCase()));
    for (const w of typed) {
      if (!have.has(w.toLowerCase()) && this.form[list].length < (list === 'keywords' ? 8 : 10)) {
        this.form[list].push(w);
        have.add(w.toLowerCase());
      }
    }
    if (list === 'keywords') this.typedKeyword = '';
    else this.typedCity = '';
  }

  protected drop(list: 'keywords' | 'cities', word: string): void {
    this.form[list] = this.form[list].filter((w) => w !== word);
  }

  protected contract(v: string): void {
    this.form.contracts = this.form.contracts.includes(v) ? this.form.contracts.filter((c) => c !== v) : [...this.form.contracts, v];
  }

  /** Everything is there but the saved jobs: saving can also turn it on. */
  protected canStart(): boolean {
    const v = this.view();
    return !!v && v.missing.every((m) => m === 'keywords') && this.form.keywords.length > 0;
  }

  protected save(v: AutoView): void {
    this.add('keywords');
    this.add('cities');
    const enabled = this.setup() ? this.canStart() : v.settings.enabled;
    const go = () => this.put({ ...this.form, enabled }, enabled && !v.settings.enabled ? 'C’est parti. La première recherche commence dans quelques minutes.' : 'Enregistré.');
    if (this.form.mode === 'auto' && v.settings.mode !== 'auto') {
      this.askAuto(go);
    } else {
      void go();
    }
  }

  private askAuto(run: () => Promise<void>): void {
    this.ask.set({
      title: 'Envoyer sans relire ?',
      text: 'Vos candidatures partiront seules de votre Gmail, avec votre CV, à l’adresse donnée par l’offre. Si quelque chose est à vérifier, l’e-mail vous attend. Vous pouvez arrêter à tout moment.',
      confirm: 'Oui, envoyer automatiquement', run,
    });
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
      this.show(await this.api.put<AutoView>('/api/career/auto-apply', s), true);
      this.notice.set(null);
      this.toast.ok(done);
    });
  }

  protected run(): Promise<void> {
    return this.act('run', async () => this.show(await this.api.post<AutoView>('/api/career/auto-apply/run')));
  }

  // ---------------------------------------------------------------- the applications

  protected read(i: Item): void {
    this.edit = { to: i.to ?? '', subject: i.subject ?? '', body: i.body };
    this.open.set(i.id);
  }

  protected send(i: Item): Promise<void> {
    return this.act(i.id, async () => {
      try {
        this.replace(await this.api.post<Item>(`/api/career/auto-apply/items/${i.id}/send`, this.edit));
        this.open.set(null);
        this.toast.ok('Candidature envoyée depuis votre Gmail.');
      } catch (e) {
        // The server keeps why it did not leave: the list shows it.
        this.toast.error(messageOf(e));
      }
      await this.refresh();
    });
  }

  protected decide(i: Item, what: 'applied' | 'skip'): Promise<void> {
    return this.act(i.id, async () => {
      this.replace(await this.api.post<Item>(`/api/career/auto-apply/items/${i.id}/${what}`));
      this.toast.ok(what === 'applied' ? 'C’est noté dans vos candidatures.' : 'Offre passée.');
    });
  }

  private replace(item: Item): void {
    this.items.update((all) => all.map((x) => (x.id === item.id ? item : x)));
  }

  protected async copy(i: Item): Promise<void> {
    try {
      await navigator.clipboard.writeText(i.body);
      this.toast.ok('Lettre copiée.');
    } catch {
      this.open.set(i.id);
      this.toast.error('La copie n’a pas marché. Sélectionnez le texte de la lettre.');
    }
  }

  // ---------------------------------------------------------------- texts

  protected missingText(): string {
    const names: Record<string, string> = { gmail: 'connecter Gmail', cv: 'créer votre CV', cv_pdf: 'ajouter votre CV en PDF', keywords: 'écrire un métier' };
    return (this.view()?.missing ?? []).filter((m) => m !== 'keywords' || !this.form.keywords.length).map((m) => names[m]).join(', ');
  }

  protected nextText(): string {
    const at = this.view()?.nextRunAt;
    if (!at) return '';
    if (new Date(at).getTime() <= Date.now() + 60_000) return 'dans quelques minutes';
    const today = tunisDay(new Date());
    const tomorrow = tunisDay(new Date(Date.now() + 86_400_000));
    const day = tunisDay(at);
    return `${day === today ? 'aujourd’hui' : day === tomorrow ? 'demain' : fmtDay(at)} à ${fmtTime(at)}`;
  }

  protected resultText(): string {
    const v = this.view();
    const r = v?.lastResult;
    if (!r || !v?.lastRunAt) return 'La première recherche n’a pas encore eu lieu.';
    const when = `Dernière recherche : ${fmtDateTime(v.lastRunAt)}.`;
    const parts = [
      r.sent ? plural(r.sent, 'envoyée', 'envoyées') : '',
      r.review ? `${plural(r.review, 'e-mail', 'e-mails')} à relire` : '',
      r.site ? `${plural(r.site, 'lettre prête', 'lettres prêtes')} pour le site de l’offre` : '',
    ].filter(Boolean).join(', ');
    const stop = r.status === 'stopped' ? STOPPED[r.reason ?? ''] ?? 'Un service ne répondait pas. Nouvel essai bientôt.' : '';
    const none = !parts && !stop ? 'Aucune nouvelle offre ne correspond.' : '';
    return [when, parts ? `${parts.charAt(0).toUpperCase()}${parts.slice(1)}.` : '', stop, none].filter(Boolean).join(' ');
  }

  protected ko(size: number): string {
    return size >= 1024 * 1024 ? `${(size / 1024 / 1024).toFixed(1).replace('.', ',')} Mo` : `${Math.max(1, Math.round(size / 1024))} Ko`;
  }
}
