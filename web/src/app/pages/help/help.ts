import { Component, ElementRef, Injector, afterNextRender, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';

export const TOPICS: { value: string; label: string }[] = [
  { value: 'bug', label: 'Signaler un bug' },
  { value: 'account', label: 'Mon compte' },
  { value: 'cv', label: 'CV et profil' },
  { value: 'offers', label: 'Offres et candidatures' },
  { value: 'practice', label: 'Entraînement' },
  { value: 'coaching', label: 'Coachs' },
  { value: 'abroad', label: 'Travailler à l’étranger' },
  { value: 'partnership', label: 'Partenariat' },
  { value: 'other', label: 'Autre chose' },
];
export const STATUS_LABEL: Record<string, string> = { open: 'En attente', answered: 'Répondu', closed: 'Fermé' };

interface Faq { q: string; a: string; topic: string }
/** Only what nextrole does today. */
const FAQ: Faq[] = [
  { topic: 'account', q: 'nextrole est-il payant ?', a: 'Non. Tout nextrole est gratuit pour le moment. L’IA a une limite par jour et par semaine.' },
  { topic: 'account', q: 'J’ai oublié mon mot de passe.', a: 'Sur la page de connexion : « Mot de passe oublié ». Un code arrive par e-mail, puis vous choisissez un nouveau mot de passe.' },
  { topic: 'account', q: 'Je ne reçois pas le code par e-mail.', a: 'Regardez dans les courriers indésirables. Le code marche 10 minutes, et vous pouvez en demander un autre après une minute. Toujours rien ? Écrivez-nous.' },
  { topic: 'account', q: 'Comment fermer mon compte ?', a: 'Dans Paramètres, en bas de la page : « Fermer mon compte ». Vos CV, candidatures et séances sont effacés.' },
  { topic: 'account', q: 'Comment recevoir les notifications par e-mail ou SMS ?', a: 'Ouvrez Notifications (la cloche en haut) puis « Comment être prévenu ». Le SMS demande un numéro au format +216.' },
  { topic: 'cv', q: 'Mon CV PDF ne s’importe pas.', a: 'Un PDF scanné (une image) ne contient pas de texte. Essayez un PDF exporté depuis Word, ou remplissez votre profil à la main.' },
  { topic: 'offers', q: 'D’où viennent les offres ?', a: 'nextrole cherche les offres sur des sites partenaires. Personne ne publie d’offre sur nextrole : vous postulez sur le site de l’annonce.' },
  { topic: 'offers', q: 'Que veut dire le score d’une offre ?', a: 'Il compare l’offre à votre profil : compétences, expérience, lieu. Ouvrez l’offre pour voir ce qui manque.' },
  { topic: 'practice', q: 'Quelle différence entre « Guidé » et « Entretien réel » ?', a: 'Guidé : des indices et un avis après chaque réponse. Entretien réel : pas d’indice, et un rapport complet à la fin.' },
  { topic: 'practice', q: 'Le micro ne marche pas.', a: 'Autorisez le micro dans le navigateur (icône à gauche de l’adresse), puis rechargez la page. Sur téléphone, utilisez Chrome ou Safari à jour.' },
  { topic: 'practice', q: 'La vidéo est-elle enregistrée ?', a: 'Non. La vidéo reste dans votre navigateur. L’avis porte sur vos réponses, jamais sur vos émotions ni votre apparence.' },
  { topic: 'coaching', q: 'Comment parler à un coach ?', a: 'Ouvrez Coachs, choisissez un coach validé, puis écrivez-lui ou réservez une séance.' },
  { topic: 'abroad', q: 'Les listes « Travailler à l’étranger » sont-elles officielles ?', a: 'Chaque étape renvoie à une page officielle lue à la date indiquée. Quand un pays n’a pas de source vérifiée, nous le disons. Vérifiez toujours sur le site officiel avant une démarche.' },
];

/** Help: the questions people ask, the contact form (also for visitors) and, signed in, the requests and their status. */
@Component({
  selector: 'nr-help',
  imports: [FormsModule, RouterLink, Icon],
  styles: `
    .faq details { border-bottom: 1px solid var(--border-default); padding: 10px 0; }
    .faq summary { cursor: pointer; font: 600 14px/20px var(--font); }
    .faq p { margin: 6px 0 0; font: 400 13px/20px var(--font); color: var(--text-secondary); }
    .rq { display: flex; justify-content: space-between; gap: 10px; align-items: center; padding: 10px 0; border-bottom: 1px solid var(--border-default); }
    .rq a { font: 600 13px/18px var(--font); }
    .gh { max-width: 1100px; margin: 0 auto; padding: 24px 20px 48px; }
  `,
  template: `
    @if (guest()) {
      <header class="gh row between"><a class="brand" routerLink="/" style="color: var(--text-primary)">nextrole</a><a class="btn btn-secondary btn-sm" routerLink="/connexion">Se connecter</a></header>
    }
    <main class="main" [class.gh]="guest()">
      <div class="ph"><div class="hd"><h1 class="d28">Aide</h1>
        <p class="b13 c-sec">Les réponses aux questions fréquentes. Sinon, écrivez-nous : une personne de l’équipe vous répond.</p></div></div>
      <div class="cols" style="align-items: flex-start">
        <div class="mc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
          <section class="card faq" aria-labelledby="h-faq">
            <h2 class="h16" id="h-faq">Questions fréquentes</h2>
            <label class="input"><svg nrIcon="search"></svg><span class="sr-only">Chercher</span>
              <input type="search" name="q" [ngModel]="q()" (ngModelChange)="q.set($event)" placeholder="Chercher : CV, micro, offres…" /></label>
            @for (f of found(); track f.q) {
              <details><summary>{{ f.q }}</summary><p>{{ f.a }}</p></details>
            } @empty {
              <p class="b13 c-sec">Pas de réponse pour « {{ q() }} ». Écrivez-nous avec le formulaire.</p>
            }
          </section>
          @if (!guest()) {
            <section class="card" aria-labelledby="h-mine">
              <h2 class="h16" id="h-mine">Mes demandes</h2>
              @for (r of requests(); track r.id) {
                <div class="rq"><span><a [routerLink]="['demandes', r.id]" dir="auto">{{ r.subject }}</a><br>
                  <span class="c11 c-sec">{{ topicLabel(r.topic) }} · {{ day(r.updatedAt) }}</span></span>
                  <span class="badge" [class.bd-s]="r.status === 'answered'" [class.bd-a]="r.status === 'open'" [class.bd-n]="r.status === 'closed'">{{ status[r.status] }}</span></div>
              } @empty {
                <p class="b13 c-sec">Aucune demande pour le moment.</p>
              }
            </section>
          }
        </div>
        <aside class="sc card" aria-labelledby="h-contact" id="contact">
          <h2 class="h16" id="h-contact">Parler à une personne</h2>
          @if (sent(); as s) {
            <p class="callout success" role="status">Message envoyé. {{ s.followed ? 'Suivez la réponse dans « Mes demandes ». Nous vous prévenons dès qu’elle arrive.' : 'Nous répondons à votre e-mail, en général sous 2 jours ouvrés.' }}</p>
            @if (s.followed) { <a class="btn btn-secondary" [routerLink]="['demandes', s.id]">Voir ma demande</a> }
            <button class="btn btn-ghost" type="button" (click)="sent.set(null)">Écrire une autre demande</button>
          } @else {
            <form (submit)="$event.preventDefault(); send()" style="display: flex; flex-direction: column; gap: 12px">
              @if (guest()) {
                <label class="field"><span class="lbl">Votre e-mail</span>
                  <span class="input"><input type="email" name="email" dir="ltr" [(ngModel)]="email" autocomplete="email" maxlength="254" required /></span></label>
              }
              <label class="field"><span class="lbl">Sujet</span>
                <span class="sel"><select name="topic" [ngModel]="topic()" (ngModelChange)="topic.set($event)">@for (t of topics; track t.value) { <option [value]="t.value">{{ t.label }}</option> }</select><svg nrIcon="chevron-down"></svg></span></label>
              <label class="field"><span class="lbl">Titre</span>
                <span class="input"><input type="text" name="subject" dir="auto" [(ngModel)]="subject" maxlength="120" required /></span></label>
              <label class="field"><span class="lbl">Votre message</span>
                <span class="input area"><textarea name="text" rows="6" dir="auto" [(ngModel)]="text" maxlength="4000" required
                  placeholder="Ce que vous faisiez, ce qui s’est passé, sur quelle page."></textarea></span></label>
              <input type="text" name="website" [(ngModel)]="website" tabindex="-1" autocomplete="off" aria-hidden="true" style="position: absolute; inset-inline-start: -9999px" />
              <p class="c11 c-sec">@if (topic() === 'bug') { Nous ajoutons, pour trouver le problème&nbsp;: {{ context.join(' · ') }}. }
                N’écrivez pas de mot de passe ni de numéro de carte.</p>
              <button class="btn btn-primary" type="submit" [disabled]="busy()"><svg nrIcon="send" class="ic-14"></svg>Envoyer</button>
            </form>
          }
          @if (info()?.email) { <p class="c11 c-sec">Ou par e-mail : <a [href]="'mailto:' + info()!.email" dir="ltr">{{ info()!.email }}</a>
            @if (info()!.contactEmail && info()!.contactEmail !== info()!.email) { <br>Coachs et partenariats : <a [href]="'mailto:' + info()!.contactEmail" dir="ltr">{{ info()!.contactEmail }}</a> }</p> }
        </aside>
      </div>
    </main>
  `,
})
export class HelpPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly auth = inject(Auth);
  private readonly route = inject(ActivatedRoute);
  protected readonly guest = signal(!!this.route.snapshot.data['guest']);
  protected readonly topics = TOPICS;
  protected readonly status = STATUS_LABEL;
  protected readonly day = fmtDay;
  protected readonly q = signal('');
  protected readonly found = computed(() => {
    const words = norm(this.q()).split(/\s+/).filter(Boolean);
    return FAQ.filter((f) => words.every((w) => norm(f.q + ' ' + f.a).includes(w)));
  });
  protected readonly requests = signal<{ id: string; topic: string; subject: string; status: string; updatedAt: string }[]>([]);
  protected readonly info = signal<{ email: string | null; contactEmail: string | null } | null>(null);
  protected readonly busy = signal(false);
  protected readonly sent = signal<{ id: string; followed: boolean } | null>(null);
  /** Added to a bug report, and shown before it leaves: the page the person comes from, their browser, their screen. */
  protected readonly context: string[];
  protected readonly topic = signal('other');
  protected email = '';
  protected subject = '';
  protected text = '';
  protected website = '';

  constructor() {
    const router = inject(Router);
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    const injector = inject(Injector);
    const user = this.auth.user();
    const from = router.currentNavigation()?.previousNavigation?.finalUrl?.toString().split(/[?#]/)[0] ?? '';
    this.context = [...(from && !from.endsWith('/aide') ? ['page ' + from] : []), browser(), `écran ${innerWidth} × ${innerHeight}`];
    if (this.guest() && user) void router.navigate([this.auth.home(user.role) + '/aide'], { queryParamsHandling: 'preserve' });
    // ?sujet=bug, from the menu or a page: the form is ready for it.
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe((p) => {
      const wanted = p.get('sujet');
      if (!TOPICS.some((t) => t.value === wanted)) return;
      this.topic.set(wanted!);
      // On a phone the form is under the questions: go straight to it.
      afterNextRender(() => setTimeout(() => host.querySelector('#h-contact')?.scrollIntoView({ block: innerWidth < 900 ? 'start' : 'nearest' })), { injector });
    });
    this.api.get<{ email: string | null; contactEmail: string | null }>('/api/account/support/info').then((i) => this.info.set(i), () => undefined);
    if (!this.guest()) void this.loadRequests();
  }

  protected topicLabel(t: string): string {
    return TOPICS.find((x) => x.value === t)?.label ?? t;
  }

  private async loadRequests(): Promise<void> {
    try {
      this.requests.set(await this.api.get('/api/account/support/requests'));
    } catch {
      // the list stays empty
    }
  }

  protected async send(): Promise<void> {
    if (this.subject.trim().length < 3 || !this.text.trim()) {
      this.toast.error('Donnez un titre (3 caractères au moins) et un message.');
      return;
    }
    this.busy.set(true);
    const context = this.topic() === 'bug' ? '\n\n' + this.context.join('\n') : '';
    try {
      const r = await this.api.post<{ id: string; followed: boolean }>('/api/account/support/contact', {
        email: this.guest() ? this.email.trim() : null, topic: this.topic(), subject: this.subject.trim(),
        text: this.text.trim().slice(0, 4000 - context.length) + context,
        website: this.website || null,
      });
      this.sent.set(r);
      this.subject = '';
      this.text = '';
      if (!this.guest()) void this.loadRequests();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}

/** « Chrome 142, Windows »: enough to look for a bug, and nothing that tells two people apart. */
function browser(): string {
  const ua = navigator.userAgent;
  const name = (/(Edg|OPR|SamsungBrowser|Firefox|Chrome)\/(\d+)/.exec(ua.replace(/Chrome\/\d+(?=.*(Edg|OPR|SamsungBrowser)\/)/, '')) ??
    /(Version)\/(\d+).*Safari/.exec(ua) ?? ['', 'navigateur inconnu', '']) as string[];
  const names: Record<string, string> = { Edg: 'Edge', OPR: 'Opera', SamsungBrowser: 'Samsung Internet', Version: 'Safari' };
  const system = /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iOS' : /Windows/.test(ua) ? 'Windows' : /Mac/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : '';
  return [`${names[name[1]] ?? name[1]} ${name[2]}`.trim(), system].filter(Boolean).join(', ');
}

function norm(s: string): string {
  return s.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '');
}
