import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDay, fmtDayShort, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { STATUS_LABEL, Status } from '../growth/model';
import { INTERVIEW_KIND, InterviewQuestion, LEVEL, PathCard, PathDetail, PathStatus, PathStep, missing, shown, yearsText } from './model';
import { ExperienceView } from './experience';
import { ProfileQuestions } from './questions';

interface Edit { title: string; org: string; text: string; skills: string[] }

const STYLES = `
  .st { gap: 14px; scroll-margin-top: 16px; }
  .st-h { display: flex; gap: 12px; align-items: flex-start; }
  .st-h .n { flex: none; width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; background: var(--bg-muted); color: var(--text-primary); font: 600 13px/1 var(--font); }
  .st-h .n.ok { background: var(--bg-accent); color: var(--text-on-accent); }
  .st-h > div { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; padding-top: 3px; }
  .rows { display: flex; flex-direction: column; margin: 0; padding: 0; list-style: none; }
  .rows > li { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; padding: 9px 0; border-top: 1px solid var(--border-default); font: 400 13px/18px var(--font); }
  .rows > li:first-child { border-top: 0; }
  .rows > li > b { flex: 1 1 160px; min-width: 0; overflow-wrap: anywhere; }
  .rows .ic { color: var(--text-brand); flex: none; }
  .it { border: 1px solid var(--border-default); border-radius: var(--r-md); min-width: 0; }
  .it[open] { border-color: var(--border-strong); }
  .it > summary { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; padding: 12px 14px; cursor: pointer; list-style: none; }
  .it > summary::-webkit-details-marker { display: none; }
  .it > summary b { flex: 1 1 200px; min-width: 0; font: 600 14px/20px var(--font); overflow-wrap: anywhere; }
  .it .chev { transition: transform .15s; color: var(--text-secondary); }
  .it[open] .chev { transform: rotate(180deg); }
  .in { display: flex; flex-direction: column; gap: 12px; padding: 0 14px 14px; font: 400 13px/19px var(--font); }
  .in p { margin: 0; overflow-wrap: anywhere; }
  .dotst { flex: none; width: 18px; height: 18px; border-radius: 50%; border: 2px solid var(--border-strong); display: grid; place-items: center; }
  .dotst.doing { border-color: var(--bg-brand-emphasis); background: linear-gradient(to top, var(--bg-brand-emphasis) 50%, transparent 50%); }
  .dotst.done { border-color: var(--bg-brand-emphasis); background: var(--bg-brand-emphasis); color: #fff; }
  .links { display: flex; flex-direction: column; gap: 6px; }
  .links a { display: inline-flex; gap: 6px; align-items: flex-start; }
  .links a .ic { margin-top: 3px; flex: none; }
  .pieces { display: flex; flex-direction: column; gap: 8px; margin: 0; padding: 0; list-style: none; }
  .pieces label { align-items: flex-start; }
  .pieces input { margin-top: 1px; flex: none; }
  .pieces .ok { color: var(--text-secondary); text-decoration: line-through; }
  dl.f { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 3px 12px; margin: 0; }
  dl.f dt { color: var(--text-secondary); }
  dl.f dd { margin: 0; overflow-wrap: anywhere; }
  .ans { white-space: pre-wrap; overflow-wrap: anywhere; margin: 0; }
  pre.code { margin: 0; padding: 12px; overflow: auto; max-height: 320px; border-radius: var(--r-md); background: var(--bg-brand-strong); color: #e9f2ec;
    font: 400 12px/18px ui-monospace, "Cascadia Mono", Consolas, monospace; direction: ltr; unicode-bidi: isolate; }
  .big { font: 600 34px/40px var(--font); letter-spacing: -.01em; white-space: nowrap; }
  .spark { width: 100%; height: 40px; overflow: visible; }
  .pbars { display: flex; flex-direction: column; gap: 12px; margin: 0; }
  .pbars > div { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 5px 10px; font: 400 13px/18px var(--font); }
  .pbars dd { margin: 0; font-weight: 600; font-variant-numeric: tabular-nums; }
  .pbars .prog { grid-column: 1 / -1; }
  .offer-me { display: flex; flex-direction: column; gap: 10px; align-items: stretch; }
  .two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px 24px; }
  .two h3 { margin: 0 0 2px; }
  @media (max-width: 640px) { .two { grid-template-columns: 1fr; } }
`;

/**
 * One job of « Mes métiers »: what the person already has, what is missing, how to learn it, the certifications that count,
 * projects built piece by piece, the CV, the interview, the offers, and how far they are.
 */
@Component({
  selector: 'nr-path',
  imports: [FormsModule, NgTemplateOutlet, RouterLink, Icon, Confirm, ExperienceView, ProfileQuestions],
  styles: STYLES,
  template: `
    <main class="main">
      <div class="crumb"><a routerLink="/app/metiers"><svg nrIcon="arrow-left" class="ic-12"></svg> Mes métiers</a></div>
      @if (gone()) {
        <div class="empty"><b>Ce métier n’est plus dans votre liste</b><span>Il a peut-être été supprimé.</span>
          <a class="btn btn-secondary" routerLink="/app/metiers">Mes métiers</a></div>
      } @else if (data(); as d) {
        @let p = d.path;
        <div class="ph">
          <div class="hd">
            <h1 class="d28">{{ p.title }}</h1>
            <span class="row wrap" style="gap: 8px"><span [class]="'badge ' + level[p.fit.level].badge">{{ level[p.fit.level].label }}</span>
              <span class="b13 c-sec">{{ level[p.fit.level].text }}</span></span>
          </div>
          @if (p.status !== 'chosen') {
            <button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="setStatus('chosen')">@if (busy() === 'status') { <span class="spin"></span> } @else { <svg nrIcon="plus"></svg> }Viser ce métier</button>
          }
        </div>

        <div class="cols">
          <div class="mc">
            @if (p.why) { <p class="callout brand" style="margin: 0"><svg nrIcon="sparkle"></svg><span>{{ p.why }}</span></p> }

            <section class="card st" aria-labelledby="s1">
              <div class="st-h"><span class="n ok" aria-hidden="true">1</span><div><h2 class="h16" id="s1">Où vous en êtes</h2>
                <span class="b13 c-sec">{{ p.fit.coreShown }} compétence{{ p.fit.coreShown > 1 ? 's' : '' }} indispensable{{ p.fit.coreShown > 1 ? 's' : '' }} sur {{ p.fit.core }}, d’après votre CV et votre profil.</span></div></div>
              <div class="two">
                <div><h3 class="t13">Vous avez déjà</h3>
                  <ul class="rows">
                    @for (n of has(); track n.name) {
                      <li><svg nrIcon="check" class="ic-14"></svg><b>{{ n.name }}</b>@if (other(n.by, n.name)) { <span class="c11 c-sec">vu dans « {{ n.by }} »</span> }</li>
                    } @empty { <li class="c-sec">Rien de précis pour ce métier dans votre profil.</li> }
                  </ul></div>
                <div><h3 class="t13">Il vous manque</h3>
                  <ul class="rows">
                    @for (n of lacks(); track n.name) {
                      <li><b>{{ n.name }}</b><span class="badge" [class.bd-w]="n.core" [class.bd-n]="!n.core">{{ n.core ? 'Indispensable' : 'Utile' }}</span>
                        @if (n.offers) { <span class="c11 c-sec">{{ n.offers }} offre{{ n.offers > 1 ? 's' : '' }} sur {{ p.offers }}</span> }</li>
                    } @empty { <li class="c-sec">Rien : toutes les compétences demandées sont dans votre profil.</li> }
                  </ul></div>
              </div>
              @if (p.fit.experience) { <div><h3 class="t13" style="margin-bottom: 8px">Votre expérience@if (p.fit.yearsAsked > 0) {, pour {{ years(p.fit.yearsAsked) }} demandés en général}</h3><nr-experience [compared]="p.fit.experience" /></div> }
              <dl class="f b13">
                @if (!p.fit.experience) { <dt>Expérience</dt><dd>{{ years(p.fit.years) }}@if (p.fit.yearsAsked > 0) {, pour {{ years(p.fit.yearsAsked) }} demandés en général}</dd> }
                @if (p.experience) { <dt>À acquérir</dt><dd>{{ p.experience }}</dd> }
                @if (p.next.length) { <dt>Ensuite</dt><dd>{{ p.next.join(', puis ') }}</dd> }
              </dl>
            </section>

            @if (!p.planned) {
              <section class="card st" aria-labelledby="s-plan">
                <h2 class="h16" id="s-plan">Votre parcours vers ce métier</h2>
                <p class="b13 c-sec" style="margin: 0">Des cours choisis pour ce qui vous manque, les certifications qui comptent vraiment, des projets à construire pas à pas, puis le CV, l’entretien et les offres.</p>
                <div><button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="plan()">
                  @if (busy() === 'plan') { <span class="spin"></span>Préparation, environ une minute… } @else { <svg nrIcon="sparkle"></svg>Créer mon parcours }</button></div>
              </section>
            } @else {
              <section class="card st" aria-labelledby="s2">
                <div class="st-h"><span class="n" [class.ok]="all('learn')" aria-hidden="true">2</span><div><h2 class="h16" id="s2">Apprendre ce qui manque</h2>
                  <span class="b13 c-sec">Dans cet ordre, à environ 8 heures par semaine.</span></div></div>
                @for (s of of('learn'); track s.id) {
                  <details class="it" [open]="s.id === first()">
                    <summary><ng-container [ngTemplateOutlet]="dot" [ngTemplateOutletContext]="{ $implicit: s }" />
                      <b>{{ s.title }}</b><span class="badge" [class.bd-w]="s.essential" [class.bd-n]="!s.essential">{{ s.essential ? 'Indispensable' : 'Utile' }}</span>
                      <span class="c11 c-sec">{{ plural(s.detail.weeks ?? 1, 'semaine', 'semaines') }}</span><svg nrIcon="chevron-down" class="ic-14 chev"></svg></summary>
                    <div class="in">
                      <p><b>But :</b> {{ s.detail.goal }}</p>
                      @if (s.resources.length) {
                        <div class="links">
                          @for (r of s.resources; track r.id) {
                            <a [href]="r.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external" class="ic-12"></svg><span>{{ r.title }} <span class="c-sec">({{ r.by }}, {{ r.lang === 'fr' ? 'en français' : 'en anglais' }})</span></span></a>
                          }
                        </div>
                      } @else { <p class="c-sec">Nous n’avons pas encore de cours vérifié pour cette compétence. La documentation officielle est un bon départ.</p> }
                      <ng-container [ngTemplateOutlet]="state" [ngTemplateOutletContext]="{ $implicit: s }" />
                    </div>
                  </details>
                } @empty { <p class="b13 c-sec" style="margin: 0">Rien à apprendre avant de postuler.</p> }
              </section>

              <section class="card st" aria-labelledby="s3">
                <div class="st-h"><span class="n" [class.ok]="all('certification')" aria-hidden="true">3</span><div><h2 class="h16" id="s3">Certifications</h2>
                  <span class="b13 c-sec">Seulement celles qui servent pour ce métier, les gratuites d’abord.</span></div></div>
                @for (s of of('certification'); track s.id) {
                  <details class="it" [open]="s.essential && s.status !== 'done'">
                    <summary><ng-container [ngTemplateOutlet]="dot" [ngTemplateOutletContext]="{ $implicit: s }" />
                      <b>{{ s.title }}</b><span class="badge" [class.bd-w]="s.essential" [class.bd-n]="!s.essential">{{ s.essential ? 'Essentielle' : 'Facultative' }}</span>
                      @if (s.certification?.free) { <span class="badge bd-s">Gratuite</span> }<svg nrIcon="chevron-down" class="ic-14 chev"></svg></summary>
                    <div class="in">
                      @if (s.detail.why) { <p>{{ s.detail.why }}</p> }
                      @if (s.certification; as c) {
                        <dl class="f">
                          <dt>Organisme</dt><dd>{{ c.issuer }}</dd>
                          <dt>Prix</dt><dd>{{ c.price }}</dd>
                          <dt>Niveau</dt><dd>{{ c.level }}</dd>
                          <dt>Préparation</dt><dd>{{ c.prep }}</dd>
                          <dt>Compétences</dt><dd>{{ c.skills.join(', ') }}</dd>
                          @if (s.detail.offers) { <dt>Demandée</dt><dd>dans {{ s.detail.offers }} offre{{ s.detail.offers > 1 ? 's' : '' }} de ce métier sur {{ s.detail.offersOf }}</dd> }
                        </dl>
                        @if (c.note) { <p class="c11 c-sec">{{ c.note }}</p> }
                        <div class="row wrap" style="gap: 8px"><a class="btn btn-secondary btn-sm" [href]="c.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Page officielle</a>
                          <span class="c11 c-sec">Vérifiée le {{ fmtDay(c.checkedOn) }}</span></div>
                      }
                      <ng-container [ngTemplateOutlet]="state" [ngTemplateOutletContext]="{ $implicit: s }" />
                    </div>
                  </details>
                } @empty { <p class="b13 c-sec" style="margin: 0">Aucune ne change vraiment la donne pour ce métier. Les projets comptent plus.</p> }
              </section>

              <section class="card st" aria-labelledby="s4">
                <div class="st-h"><span class="n" [class.ok]="all('project')" aria-hidden="true">4</span><div><h2 class="h16" id="s4">Projets, pas à pas</h2>
                  <span class="b13 c-sec">De quoi montrer ce que vous savez faire. Cochez chaque étape finie.</span></div></div>
                @for (s of of('project'); track s.id) {
                  <details class="it" [open]="s.status === 'doing' || ($first && s.status !== 'done')">
                    <summary><ng-container [ngTemplateOutlet]="dot" [ngTemplateOutletContext]="{ $implicit: s }" />
                      <b>{{ s.title }}</b><span class="c11 c-sec">{{ built(s) }} · {{ plural(s.detail.weeks ?? 1, 'semaine', 'semaines') }}</span><svg nrIcon="chevron-down" class="ic-14 chev"></svg></summary>
                    <div class="in">
                      @if (s.detail.why) { <p>{{ s.detail.why }}</p> }
                      <p class="c-sec">{{ (s.detail.skills ?? []).join(', ') }}</p>
                      <ol class="pieces">
                        @for (b of s.detail.build ?? []; track $index; let i = $index) {
                          <li><label class="check"><input type="checkbox" [checked]="b.done" [disabled]="!!busy()" (change)="piece(s, i, !b.done)" /><span [class.ok]="b.done">{{ b.text }}</span></label></li>
                        }
                      </ol>
                      @if (s.detail.result) { <p><b>À la fin :</b> {{ s.detail.result }}</p> }
                      <ng-container [ngTemplateOutlet]="state" [ngTemplateOutletContext]="{ $implicit: s }" />
                    </div>
                  </details>
                } @empty { <p class="b13 c-sec" style="margin: 0">Pas de projet proposé. Refaites le parcours dans quelques minutes.</p> }
              </section>

              @if (one('cv'); as s) {
                <section class="card st" aria-labelledby="s5">
                  <div class="st-h"><span class="n" [class.ok]="s.status === 'done'" aria-hidden="true">5</span><div><h2 class="h16" id="s5">Votre CV pour ce métier</h2>
                    <span class="b13 c-sec">Vos informations, rangées pour ce métier. Rien n’est inventé.</span></div></div>
                  <div class="row wrap" style="gap: 8px 16px"><a class="btn btn-secondary btn-sm" routerLink="/app/cv/creer" [queryParams]="{ poste: p.title }"><svg nrIcon="file-text"></svg>Créer ce CV</a>
                    <ng-container [ngTemplateOutlet]="tick" [ngTemplateOutletContext]="{ $implicit: s }" /></div>
                </section>
              }
            }

            <section class="card st" aria-labelledby="s6">
              <div class="st-h">@if (p.planned) { <span class="n" [class.ok]="one('interview')?.status === 'done'" aria-hidden="true">6</span> }<div><h2 class="h16" id="s6">Préparer l’entretien</h2>
                <span class="b13 c-sec">Les questions de ce métier, d’après les offres, votre CV et ce qui vous manque.</span></div></div>
              @if (d.interview; as iv) {
                @for (q of iv.questions; track q.n) {
                  <details class="it">
                    <summary><b style="font-weight: 500">{{ short(q.question) }}</b>
                      @if (q.mark === 'known') { <span class="badge bd-s">Je sais</span> } @else if (q.mark === 'review') { <span class="badge bd-w">À revoir</span> }
                      <span class="c11 c-sec">{{ KIND[q.kind] }}{{ q.skill ? ' · ' + q.skill : '' }}</span><svg nrIcon="chevron-down" class="ic-14 chev"></svg></summary>
                    <div class="in">
                      @if (short(q.question) !== q.question) {
                        @for (part of parts(q.question); track $index) { @if (part.code) { <pre class="code"><code>{{ part.text }}</code></pre> } @else { <p class="ans">{{ part.text }}</p> } }
                      }
                      @if (q.why) { <p class="c-sec">{{ q.why }}</p> }
                      @if (seen().has(q.n)) {
                        <b class="t13">Une bonne réponse</b>
                        @for (part of parts(q.answer); track $index) { @if (part.code) { <pre class="code"><code>{{ part.text }}</code></pre> } @else { <p class="ans">{{ part.text }}</p> } }
                        <div class="row wrap" style="gap: 8px">
                          <button class="btn btn-sm" type="button" [class.btn-primary]="q.mark === 'known'" [class.btn-secondary]="q.mark !== 'known'" [attr.aria-pressed]="q.mark === 'known'" [disabled]="!!busy()" (click)="mark(q, 'known')"><svg nrIcon="check"></svg>Je sais</button>
                          <button class="btn btn-sm" type="button" [class.btn-primary]="q.mark === 'review'" [class.btn-secondary]="q.mark !== 'review'" [attr.aria-pressed]="q.mark === 'review'" [disabled]="!!busy()" (click)="mark(q, 'review')"><svg nrIcon="refresh"></svg>À revoir</button>
                        </div>
                      } @else {
                        <div><button class="btn btn-secondary btn-sm" type="button" (click)="reveal(q.n)"><svg nrIcon="eye"></svg>J’ai ma réponse, voir la vôtre</button></div>
                      }
                    </div>
                  </details>
                }
              }
              <div class="row wrap" style="gap: 8px">
                <button class="btn btn-sm" type="button" [class.btn-primary]="!d.interview" [class.btn-ghost]="!!d.interview" [disabled]="!!busy()" (click)="interview()">
                  @if (busy() === 'interview') { <span class="spin"></span>Écriture, environ une minute… } @else { <svg [nrIcon]="d.interview ? 'refresh' : 'sparkle'"></svg>{{ d.interview ? 'D’autres questions' : 'Préparer mes questions' }} }</button>
                <a class="btn btn-secondary btn-sm" routerLink="/app/entrainement" [queryParams]="{ metier: p.id }"><svg nrIcon="mic"></svg>Faire un entretien blanc</a>
                @if (one('interview'); as s) { <ng-container [ngTemplateOutlet]="tick" [ngTemplateOutletContext]="{ $implicit: s }" /> }
              </div>
              @if (d.weak.length) {
                <div style="display: flex; flex-direction: column; gap: 4px"><h3 class="t13" style="margin: 0">À travailler en priorité</h3>
                  <ul class="rows">
                    @for (w of d.weak; track w.skill) {
                      <li><b>{{ w.skill }}</b>@for (r of w.resources; track r.id) { <a class="c11" [href]="r.url" target="_blank" rel="noopener noreferrer">{{ r.title }}</a> }</li>
                    }
                  </ul></div>
              }
            </section>

            <section class="card st" aria-labelledby="s7">
              <div class="st-h">@if (p.planned) { <span class="n" [class.ok]="one('apply')?.status === 'done'" aria-hidden="true">7</span> }<div><h2 class="h16" id="s7">Postuler</h2>
                <span class="b13 c-sec">{{ p.offers ? plural(p.offers, 'offre', 'offres') + ' de ce métier ces 60 derniers jours.' : 'Pas d’offre pour ce métier en ce moment. Nous cherchons chaque jour : continuez à vous préparer.' }}</span></div></div>
              @if (p.examples.length) {
                <ul class="rows">
                  @for (o of p.examples; track o.id) {
                    <li><b>{{ o.title }}</b><span class="c11 c-sec">{{ o.company || 'Entreprise non précisée' }} · {{ o.source }}</span>
                      <a class="btn btn-ghost btn-sm" [href]="o.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a></li>
                  }
                </ul>
              }
              <div class="row wrap" style="gap: 8px">
                @if (p.offers) { <a class="btn btn-secondary btn-sm" routerLink="/app/offres" [queryParams]="{ q: p.keywords[0] ?? p.title }"><svg nrIcon="search"></svg>Voir les offres</a> }
                <a class="btn btn-secondary btn-sm" routerLink="/app/candidatures/auto"><svg nrIcon="send"></svg>Candidatures automatiques</a>
                @if (one('apply'); as s) { <ng-container [ngTemplateOutlet]="tick" [ngTemplateOutletContext]="{ $implicit: s }" /> }
              </div>
            </section>
          </div>

          <aside class="sc">
            <section class="card" aria-labelledby="h-prog">
              <h2 class="h16" id="h-prog">Vos progrès</h2>
              <div class="row" style="gap: 14px; align-items: flex-end"><span class="big">{{ p.fit.score }}&nbsp;%</span><span class="c11 c-sec" style="padding-bottom: 6px">de ce que demande ce métier{{ change() }}</span></div>
              @if (line(); as l) {
                <svg class="spark" viewBox="0 0 100 40" preserveAspectRatio="none" role="img" [attr.aria-label]="l.label">
                  <polyline [attr.points]="l.points" fill="none" stroke="#1f8a5b" stroke-width="2" vector-effect="non-scaling-stroke" stroke-linejoin="round" stroke-linecap="round" /></svg>
                <span class="row between c11 c-sec" style="margin-top: -6px"><span>{{ l.from }}</span><span>{{ l.to }}</span></span>
              }
              <dl class="pbars">
                <div><dt>Compétences dans votre profil</dt><dd>{{ p.fit.coreShown + p.fit.usefulShown }}/{{ p.fit.core + p.fit.useful }}</dd><span class="prog" aria-hidden="true"><span [style.width.%]="share(p.fit.coreShown + p.fit.usefulShown, p.fit.core + p.fit.useful)"></span></span></div>
                @for (r of bars(); track r.label) {
                  <div><dt>{{ r.label }}</dt><dd>{{ r.done }}/{{ r.of }}</dd><span class="prog" aria-hidden="true"><span [style.width.%]="share(r.done, r.of)"></span></span></div>
                }
              </dl>
              @if (lacks().length) { <p class="c11 c-sec" style="margin: 0">Il reste : {{ leftText() }}.</p> }
              <p class="c11 c-sec" style="margin: 0">Ce chiffre bouge quand votre profil change et quand vous finissez une étape.</p>
            </section>
            <nr-profile-questions [questions]="d.questions" (changed)="reload()" />
            <section class="card" aria-label="Ce métier" style="gap: 4px; align-items: flex-start">
              @if (p.planned) { <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="askPlan()"><svg nrIcon="refresh"></svg>Refaire le parcours</button> }
              @if (p.status === 'chosen') { <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="setStatus('proposed')"><svg nrIcon="undo"></svg>Ne plus viser ce métier</button> }
              <button class="btn btn-ghost btn-sm" type="button" style="color: var(--text-danger)" [disabled]="!!busy()" (click)="askDelete(p)"><svg nrIcon="trash"></svg>Supprimer ce métier</button>
            </section>
          </aside>
        </div>
      } @else if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="reload()">Réessayer</button></div>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
      <nr-confirm [(ask)]="ask" />
    </main>

    <ng-template #dot let-s>
      <span class="dotst" [class.doing]="s.status === 'doing'" [class.done]="s.status === 'done'" aria-hidden="true">@if (s.status === 'done') { <svg nrIcon="check" class="ic-12"></svg> }</span><span class="sr-only">{{ statusLabel(s) }}</span>
    </ng-template>
    <ng-template #state let-s>
      <div class="seg" role="group" [attr.aria-label]="'Où vous en êtes : ' + s.title" style="align-self: flex-start">
        @for (v of statuses; track v) { <button type="button" [class.is-active]="s.status === v" [attr.aria-pressed]="s.status === v" [disabled]="!!busy()" (click)="setStep(s, v)">{{ STATUS[v] }}</button> }
      </div>
      @if (s.proposal) {
        <div class="callout brand offer-me" role="status">
          <b class="t13">Bravo ! L’ajouter à votre profil ?</b>
          <label class="field"><span class="lbl">Titre</span><span class="input"><input type="text" maxlength="160" [(ngModel)]="edit(s).title" /></span></label>
          @if (s.proposal.kind === 'education') { <label class="field"><span class="lbl">Organisme</span><span class="input"><input type="text" maxlength="120" [(ngModel)]="edit(s).org" /></span></label> }
          @if (s.proposal.kind !== 'skill') { <label class="field"><span class="lbl">Ce que vous avez fait</span><span class="input area"><textarea rows="3" maxlength="600" [(ngModel)]="edit(s).text"></textarea></span></label> }
          @if (s.proposal.skills.length) {
            <span class="row wrap" style="gap: 6px 14px">@for (k of s.proposal.skills; track k) { <label class="check"><input type="checkbox" [checked]="edit(s).skills.includes(k)" (change)="toggle(s, k)" />{{ k }}</label> }</span>
          }
          <span class="row wrap" style="gap: 8px"><button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy()" (click)="answer(s, true)">Ajouter à mon profil</button>
            <button class="btn btn-ghost btn-sm" type="button" [disabled]="!!busy()" (click)="answer(s, false)">Non merci</button></span>
        </div>
      } @else if (s.profileStatus === 'added') { <span class="c11 c-sec"><svg nrIcon="check" class="ic-12"></svg> Ajouté à votre profil</span> }
    </ng-template>
    <ng-template #tick let-s>
      <label class="check"><input type="checkbox" [checked]="s.status === 'done'" [disabled]="!!busy()" (change)="setStep(s, s.status === 'done' ? 'todo' : 'done')" />C’est fait</label>
    </ng-template>
  `,
})
export class PathPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id') ?? '';

  protected readonly data = signal<PathDetail | null>(null);
  protected readonly error = signal('');
  protected readonly gone = signal(false);
  protected readonly busy = signal<string | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  /** The interview answers the person asked to see. */
  protected readonly seen = signal<ReadonlySet<number>>(new Set());
  private readonly edits = new Map<string, Edit>();

  protected readonly level = LEVEL;
  protected readonly STATUS = STATUS_LABEL;
  protected readonly KIND = INTERVIEW_KIND;
  protected readonly statuses: Status[] = ['todo', 'doing', 'done'];
  protected readonly fmtDay = fmtDay;
  protected readonly plural = plural;
  protected readonly years = yearsText;

  protected readonly has = computed(() => (this.data() ? shown(this.data()!.path.fit) : []));
  protected readonly lacks = computed(() => (this.data() ? missing(this.data()!.path.fit) : []));
  /** The first thing left to learn: open when the page opens. */
  protected readonly first = computed(() => this.of('learn').find((s) => s.status !== 'done')?.id);

  protected readonly bars = computed(() => {
    const g = this.data()?.path.progress;
    return !g ? [] : [
      { label: 'Apprentissages finis', done: g.learnDone, of: g.learn },
      { label: 'Certifications obtenues', done: g.certificationsDone, of: g.certifications },
      { label: 'Projets finis', done: g.projectsDone, of: g.projects },
      { label: 'Questions d’entretien sues', done: g.interviewKnown, of: g.interview },
    ].filter((r) => r.of > 0);
  });

  /** The score, day by day: shown from the second day on. */
  protected readonly line = computed(() => {
    const s = this.data()?.scores ?? [];
    if (s.length < 2) return null;
    const at = s.map((x) => new Date(x.day + 'T12:00:00').getTime());
    const span = Math.max(1, at[at.length - 1] - at[0]);
    const low = Math.max(0, Math.min(...s.map((x) => x.score)) - 5);
    const high = Math.min(100, Math.max(...s.map((x) => x.score)) + 5);
    const points = s.map((x, i) => `${((at[i] - at[0]) / span) * 100},${38 - ((x.score - low) / Math.max(1, high - low)) * 36}`).join(' ');
    const a = s[0];
    const b = s[s.length - 1];
    return {
      points, from: `${fmtDayShort(a.day)} : ${a.score} %`, to: `${fmtDayShort(b.day)} : ${b.score} %`,
      label: `Votre niveau pour ce métier : ${a.score} % le ${fmtDay(a.day)}, ${b.score} % le ${fmtDay(b.day)}`,
    };
  });

  constructor() {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    try {
      this.data.set(await this.api.get<PathDetail>(`/api/career/paths/${this.id}`));
      this.error.set('');
    } catch (e) {
      if (e instanceof ApiError && (e.status === 404 || e.status === 400)) this.gone.set(true);
      else if (this.data()) this.toast.error(messageOf(e));
      else this.error.set(messageOf(e));
    }
  }

  // ---------------------------------------------------------------- what is shown

  protected of(kind: PathStep['kind']): PathStep[] {
    return (this.data()?.steps ?? []).filter((s) => s.kind === kind);
  }

  protected one(kind: PathStep['kind']): PathStep | undefined {
    return this.of(kind)[0];
  }

  protected all(kind: PathStep['kind']): boolean {
    return this.of(kind).every((s) => s.status === 'done');
  }

  protected statusLabel(s: PathStep): string {
    return STATUS_LABEL[s.status];
  }

  protected built(s: PathStep): string {
    const b = s.detail.build ?? [];
    return `${b.filter((x) => x.done).length}/${b.length} étapes`;
  }

  protected other(by: string | null, name: string): boolean {
    return !!by && by.toLowerCase() !== name.toLowerCase();
  }

  protected share(n: number, of: number): number {
    return of ? (n / of) * 100 : 0;
  }

  protected change(): string {
    const s = this.data()?.scores ?? [];
    const by = s.length > 1 ? s[s.length - 1].score - s[0].score : 0;
    return by > 0 ? `, + ${by} points depuis le ${fmtDay(s[0].day)}` : '';
  }

  protected leftText(): string {
    const names = this.lacks().map((n) => n.name);
    return names.slice(0, 6).join(', ') + (names.length > 6 ? ` et ${names.length - 6} de plus` : '');
  }

  protected short(question: string): string {
    const line = question.split('\n')[0].trim();
    return line.length <= 170 ? line : line.slice(0, 168).replace(/\s+\S*$/, '') + '…';
  }

  /** A text and its code blocks. */
  protected parts(text: string): { code: boolean; text: string }[] {
    return text.split(/```[\w+#-]*\n?/).map((t, i) => ({ code: i % 2 === 1, text: i % 2 === 1 ? t.replace(/\s+$/, '') : t.trim() })).filter((x) => x.text);
  }

  protected reveal(n: number): void {
    this.seen.update((s) => new Set([...s, n]));
  }

  // ---------------------------------------------------------------- what the person does

  protected setStatus(status: PathStatus): Promise<void> {
    return this.act('status', async () => {
      const path = await this.api.patch<PathCard>(`/api/career/paths/${this.id}`, { status });
      this.data.update((d) => d && { ...d, path });
      this.toast.ok(status === 'chosen' ? 'Métier visé. Vos offres en tiennent compte.' : 'Vous ne visez plus ce métier. Votre parcours est gardé.');
    });
  }

  protected plan(): Promise<void> {
    return this.act('plan', async () => {
      this.data.set(await this.api.post<PathDetail>(`/api/career/paths/${this.id}/plan`));
      this.toast.ok('Votre parcours est prêt.');
    });
  }

  protected askPlan(): void {
    this.ask.set({
      title: 'Refaire le parcours ?', confirm: 'Refaire',
      text: 'Ce que vous avez commencé ou fini reste. Les étapes pas encore commencées sont remplacées. Cela prend environ une minute.',
      run: async () => {
        this.data.set(await this.api.post<PathDetail>(`/api/career/paths/${this.id}/plan`));
        this.toast.ok('Votre parcours est à jour.');
      },
    });
  }

  protected askDelete(p: PathCard): void {
    this.ask.set({
      title: 'Supprimer ce métier ?', confirm: 'Supprimer', danger: true,
      text: `« ${p.title} », son parcours et ses questions d’entretien seront supprimés. Ce que vous avez ajouté à votre profil reste.`,
      run: async () => {
        await this.api.delete(`/api/career/paths/${this.id}`);
        this.toast.ok('Métier supprimé.');
        void this.router.navigate(['/app/metiers']);
      },
    });
  }

  protected setStep(s: PathStep, status: Status): Promise<void> {
    if (s.status === status) return Promise.resolve();
    return this.act(s.id, async () => this.data.set(await this.api.patch<PathDetail>(`/api/career/paths/${this.id}/steps/${s.id}`, { status })));
  }

  protected piece(s: PathStep, piece: number, done: boolean): Promise<void> {
    return this.act(s.id, async () => this.data.set(await this.api.patch<PathDetail>(`/api/career/paths/${this.id}/steps/${s.id}`, { piece, done })));
  }

  protected edit(s: PathStep): Edit {
    let e = this.edits.get(s.id);
    if (!e) {
      e = { title: s.proposal?.title ?? '', org: s.proposal?.org ?? '', text: s.proposal?.text ?? '', skills: [...(s.proposal?.skills ?? [])] };
      this.edits.set(s.id, e);
    }
    return e;
  }

  protected toggle(s: PathStep, skill: string): void {
    const e = this.edit(s);
    e.skills = e.skills.includes(skill) ? e.skills.filter((x) => x !== skill) : [...e.skills, skill];
  }

  protected answer(s: PathStep, accept: boolean): Promise<void> {
    return this.act(s.id, async () => {
      this.data.set(await this.api.post<PathDetail>(`/api/career/paths/${this.id}/steps/${s.id}/profile`, accept ? { accept, ...this.edit(s) } : { accept }));
      this.edits.delete(s.id);
      if (accept) this.toast.ok('Ajouté à votre profil.');
    });
  }

  protected interview(): Promise<void> {
    return this.act('interview', async () => {
      this.data.set(await this.api.post<PathDetail>(`/api/career/paths/${this.id}/interview`));
      this.seen.set(new Set());
      this.toast.ok('Vos questions sont prêtes.');
    });
  }

  protected mark(q: InterviewQuestion, mark: 'known' | 'review'): Promise<void> {
    return this.act('mark', async () => this.data.set(
      await this.api.patch<PathDetail>(`/api/career/paths/${this.id}/interview`, { question: q.n, mark: q.mark === mark ? '' : mark })));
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
