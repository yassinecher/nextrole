import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, ApiError, Params, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';

interface Totals { requests: number; failed: number; incomplete: number; costUsd: number; tokensIn: number; tokensOut: number; tokensCached: number; seconds: number; characters: number; users: number }
interface Day { day: string; requests: number; failed: number; incomplete: number; costUsd: number }
interface Group { key: string; label: string; requests: number; failed: number; incomplete: number; costUsd: number; tokensIn: number; tokensOut: number }
interface Interviews {
  started: number; completed: number; abandoned: number; open: number; deleted: number; failedRequests: number; completedPartial: number;
  costCompletedUsd: number; averageCompletedUsd: number | null; targetUsd: number | null; overTarget: boolean; abandonAfterHours: number;
}
interface SessionCost { sessionId: string; type: string; mode: string; language: string; status: string; startedAt: string; requests: number; incomplete: number; costUsd: number }
interface Line {
  id: number; at: string; kind: string; provider: string; model: string; feature: string; ok: boolean; error: string | null;
  tokensIn: number; tokensOut: number; tokensCached: number; units: number | null; unit: string | null; costUsd: number | null;
  costSource: string | null; incomplete: string | null; ms: number; sessionId: string | null; language: string | null;
}
interface Summary {
  totals: Totals; days: Day[]; byProvider: Group[]; byModel: Group[]; byFeature: Group[]; byKind: Group[]; interviews: Interviews;
  topSessions: SessionCost[]; topOperations: Line[]; monthSpentUsd: number; monthlyBudgetUsd: number | null; choices: Record<string, string[]>;
}
interface LogPage { lines: Line[]; total: number; page: number; size: number }
interface Price { id: string; provider: string; model: string; unit: string; inputPer1m: number | null; outputPer1m: number | null; cachedPer1m: number | null; unitPrice: number | null; validFrom: string; validTo: string | null; source: string }
interface Limit { id: string; scope: 'provider' | 'internal'; provider: string; metric: string; value: number; period: string; source: string | null; note: string | null; used: number | null }
interface AiSettings { dailyCallsPerUser: number; monthlyBudgetUsd: number | null; targetCostPerInterviewUsd: number | null; abandonAfterHours: number }

type Filters = { from: string; to: string; provider: string; model: string; feature: string; kind: string; status: string; language: string; interviewType: string; mode: string };

const KIND: Record<string, string> = { chat: 'Texte', stt: 'Voix → texte', tts: 'Texte → voix', live: 'Appel en direct', api: 'Autre API' };
const WHY: Record<string, string> = { no_price: 'pas de prix', no_usage: 'usage inconnu', legacy: 'ancien' };
const STATUS: Record<string, string> = { completed: 'Terminé', abandoned: 'Abandonné', open: 'En cours', deleted: 'Supprimé' };
const PERIOD: Record<string, string> = { minute: 'minute', hour: 'heure', day: 'jour', month: 'mois', total: 'au total' };

const money = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 4 });
const int = new Intl.NumberFormat('fr-FR');
const when = new Intl.DateTimeFormat('fr-FR', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Africa/Tunis' });

function iso(d: Date): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Tunis' }).format(d);
}

/**
 * §8 A B D E F: what the AI and the other APIs cost, from ai.usage. Figures only: never a prompt, a CV or an answer, never a key.
 * A line without price or usage is « incomplète », never counted as free. Days are Tunis days.
 */
@Component({
  selector: 'nr-admin-usage',
  imports: [FormsModule, Icon, Modal],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Consommation IA et API</h1>
          <p class="b13 c-sec">Des chiffres seulement : ni texte envoyé, ni CV, ni réponse. Jours de Tunis.</p>
        </div>
        <a class="btn btn-secondary" [href]="csv()" download><svg nrIcon="download"></svg>Exporter (CSV)</a>
      </div>

      <form class="card filters" (ngSubmit)="apply()" aria-label="Filtres">
        <label class="field"><span class="lbl">Du</span><span class="input"><input type="date" name="from" [(ngModel)]="f.from"></span></label>
        <label class="field"><span class="lbl">Au</span><span class="input"><input type="date" name="to" [(ngModel)]="f.to"></span></label>
        @for (k of selects; track k.key) {
          <label class="field"><span class="lbl">{{ k.label }}</span>
            <span class="sel"><select [name]="k.key" [(ngModel)]="f[k.key]">
              <option value="">Tous</option>
              @for (o of options(k.key); track o.v) { <option [value]="o.v">{{ o.t }}</option> }
            </select><svg nrIcon="chevron-down"></svg></span></label>
        }
        <div class="row" style="align-self: end">
          <button class="btn btn-ghost" type="button" (click)="reset()">Effacer</button>
          <button class="btn btn-primary" type="submit">Afficher</button>
        </div>
      </form>

      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }} <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (!data()) {
        <div class="loading sk" aria-live="polite"><span class="spin"></span>Chargement…</div>
      } @else {
        @let d = data()!;
        @let t = d.totals;
        @let iv = d.interviews;
        <div class="kpis">
          <div class="card kpi"><span class="c11 c-sec">Coût connu</span><b class="d28">{{ usd(t.costUsd) }} $</b>
            <span class="c11 c-sec">{{ count(t.requests) }} requêtes · {{ count(t.users) }} personnes</span></div>
          <div class="card kpi"><span class="c11 c-sec">Échecs</span><b class="d28">{{ count(t.failed) }}</b>
            <span class="c11 c-sec">{{ pct(t.failed, t.requests) }} des requêtes</span></div>
          <div class="card kpi" [class.warn]="t.incomplete > 0"><span class="c11 c-sec">Incomplètes</span><b class="d28">{{ count(t.incomplete) }}</b>
            <span class="c11 c-sec">Sans prix ou sans usage : pas comptées à 0</span></div>
          <div class="card kpi"><span class="c11 c-sec">Jetons</span><b class="d28">{{ count(t.tokensIn + t.tokensOut) }}</b>
            <span class="c11 c-sec">entrée {{ count(t.tokensIn) }} · sortie {{ count(t.tokensOut) }} · cache {{ count(t.tokensCached) }}</span></div>
          <div class="card kpi"><span class="c11 c-sec">Voix</span><b class="d28">{{ count(t.seconds) }} s</b>
            <span class="c11 c-sec">{{ count(t.characters) }} caractères lus</span></div>
          <div class="card kpi"><span class="c11 c-sec">Ce mois-ci</span><b class="d28">{{ usd(d.monthSpentUsd) }} $</b>
            <span class="c11 c-sec">{{ d.monthlyBudgetUsd != null ? 'sur ' + usd(d.monthlyBudgetUsd) + ' $' : 'pas de budget fixé' }}</span></div>
        </div>

        <div class="grid2">
          <section class="card" aria-labelledby="h-days">
            <div class="card-h"><h2 class="h16" id="h-days">Coût par jour</h2><span class="c11 c-sec">{{ d.days.length }} jours</span></div>
            <svg class="chart" [attr.viewBox]="'0 0 ' + chartW + ' 140'" role="img" [attr.aria-label]="'Coût par jour, au plus ' + usd(maxDay()) + ' dollars'">
              @for (b of bars(); track b.day) {
                <rect [attr.x]="b.x" [attr.y]="b.y" [attr.width]="b.w" [attr.height]="b.h" rx="1.5" [class.fail]="b.failed"><title>{{ b.day }} : {{ usd(b.cost) }} $ · {{ b.requests }} requêtes{{ b.failed ? ', ' + b.failed + ' en échec' : '' }}</title></rect>
              }
              <line x1="0" [attr.x2]="chartW" y1="120" y2="120" class="axis" />
            </svg>
            <div class="row between c11 c-sec" dir="ltr"><span>{{ d.days[0]?.day }}</span><span>max {{ usd(maxDay()) }} $</span><span>{{ d.days.at(-1)?.day }}</span></div>
          </section>

          <section class="card" aria-labelledby="h-iv">
            <div class="card-h"><h2 class="h16" id="h-iv">Entretiens d’entraînement</h2>
              <button class="btn btn-ghost btn-sm" type="button" (click)="editTarget(iv)">Objectif</button></div>
            <div class="ivs">
              <span><b class="h16">{{ iv.started }}</b><span class="c11 c-sec">commencés</span></span>
              <span><b class="h16">{{ iv.completed }}</b><span class="c11 c-sec">terminés (rapport écrit)</span></span>
              <span><b class="h16">{{ iv.abandoned }}</b><span class="c11 c-sec">abandonnés ({{ iv.abandonAfterHours }} h sans rien)</span></span>
              <span><b class="h16">{{ iv.open }}</b><span class="c11 c-sec">en cours</span></span>
            </div>
            <div class="row between b13"><span>Coût moyen d’un entretien terminé</span>
              <b>{{ iv.averageCompletedUsd != null ? usd(iv.averageCompletedUsd) + ' $' : '—' }}</b></div>
            <div class="row between b13"><span>Objectif</span><b>{{ iv.targetUsd != null ? usd(iv.targetUsd) + ' $' : 'pas fixé' }}</b></div>
            @if (iv.overTarget) {
              <p class="callout danger" role="alert"><svg nrIcon="info"></svg>Le coût moyen dépasse l’objectif.</p>
            }
            @if (iv.completedPartial) {
              <p class="c11 c-sec">{{ iv.completedPartial }} entretien(s) terminé(s) ont des lignes incomplètes : leur coût est un minimum.</p>
            }
            <p class="c11 c-sec">{{ iv.failedRequests }} requêtes en échec pendant ces entretiens · {{ iv.deleted }} supprimés par leur auteur.</p>
          </section>
        </div>

        <div class="grid2">
          @for (g of groups(); track g.title) {
            <section class="card" [attr.aria-label]="g.title">
              <div class="card-h"><h2 class="h16">{{ g.title }}</h2></div>
              <div class="tbl-box"><table class="tbl">
                <thead><tr><th scope="col">{{ g.col }}</th><th scope="col" class="n">Requêtes</th><th scope="col" class="n">Échecs</th><th scope="col" class="n">Incompl.</th><th scope="col" class="n">Coût $</th></tr></thead>
                <tbody>
                  @for (r of g.rows; track r.key) {
                    <tr><td><bdi>{{ g.kind ? kindOf(r.key) : r.label }}</bdi></td><td class="n">{{ count(r.requests) }}</td><td class="n">{{ count(r.failed) }}</td>
                      <td class="n">{{ count(r.incomplete) }}</td><td class="n">{{ usd(r.costUsd) }}</td></tr>
                  } @empty { <tr><td colspan="5" class="c-sec">Rien sur cette période.</td></tr> }
                </tbody>
              </table></div>
            </section>
          }
        </div>

        <section class="card" aria-labelledby="h-top">
          <div class="card-h"><h2 class="h16" id="h-top">Entretiens les plus chers</h2><span class="c11 c-sec">Identifiant de séance seulement</span></div>
          <div class="tbl-box"><table class="tbl">
            <thead><tr><th scope="col">Séance</th><th scope="col">Type</th><th scope="col">Langue</th><th scope="col">État</th><th scope="col">Début</th><th scope="col" class="n">Requêtes</th><th scope="col" class="n">Coût $</th><th scope="col"><span class="sr-only">Lignes</span></th></tr></thead>
            <tbody>
              @for (s of d.topSessions; track s.sessionId) {
                <tr><td class="mono">{{ s.sessionId.slice(0, 8) }}</td><td>{{ s.type }}{{ s.mode ? ' · ' + s.mode : '' }}</td><td>{{ s.language ?? '—' }}</td>
                  <td>{{ statusOf(s.status) }}</td><td>{{ at(s.startedAt) }}</td><td class="n">{{ s.requests }}{{ s.incomplete ? ' (' + s.incomplete + ' incompl.)' : '' }}</td>
                  <td class="n">{{ usd(s.costUsd) }}</td><td><button class="btn btn-ghost btn-sm" type="button" (click)="showSession(s.sessionId)">Lignes</button></td></tr>
              } @empty { <tr><td colspan="8" class="c-sec">Aucun entretien sur cette période.</td></tr> }
            </tbody>
          </table></div>
        </section>

        <section class="card" aria-labelledby="h-logs">
          <div class="card-h"><h2 class="h16" id="h-logs">Journal des requêtes</h2>
            <span class="row" style="gap: 6px">
              @if (session()) { <button class="chip" type="button" (click)="showSession(null)">Séance {{ session()!.slice(0, 8) }} <svg nrIcon="x"></svg></button> }
              <span class="sel sm"><select [ngModel]="sort()" (ngModelChange)="sort.set($event); loadLogs(0)" name="sort" aria-label="Trier">
                <option value="recent">Les plus récentes</option><option value="cost">Les plus chères</option></select><svg nrIcon="chevron-down"></svg></span>
            </span></div>
          @if (logs(); as l) {
            <div class="tbl-box"><table class="tbl">
              <thead><tr><th scope="col">Quand</th><th scope="col">Type</th><th scope="col">Fournisseur · modèle</th><th scope="col">Fonction</th><th scope="col" class="n">Entrée</th><th scope="col" class="n">Sortie</th><th scope="col" class="n">Unités</th><th scope="col" class="n">Coût $</th><th scope="col" class="n">ms</th></tr></thead>
              <tbody>
                @for (r of l.lines; track r.id) {
                  <tr [class.bad]="!r.ok"><td>{{ at(r.at) }}</td><td>{{ kindOf(r.kind) }}</td>
                    <td><bdi class="mono">{{ r.provider }} · {{ r.model }}</bdi>@if (!r.ok) { <br><span class="c11 c-danger mono">{{ r.error }}</span> }</td>
                    <td class="mono">{{ r.feature }}</td><td class="n">{{ count(r.tokensIn) }}</td><td class="n">{{ count(r.tokensOut) }}{{ r.tokensCached ? ' (+' + r.tokensCached + ' cache)' : '' }}</td>
                    <td class="n">{{ r.units != null ? count(r.units) + ' ' + (r.unit ?? '') : '—' }}</td>
                    <td class="n">@if (r.costUsd != null) { {{ usd(r.costUsd) }} } @else { <span class="badge bd-w">{{ why(r.incomplete) }}</span> }</td>
                    <td class="n">{{ r.ms }}</td></tr>
                } @empty { <tr><td colspan="9" class="c-sec">Aucune requête.</td></tr> }
              </tbody>
            </table></div>
            <div class="row between c11 c-sec">
              <span>{{ count(l.total) }} lignes</span>
              <span class="row" style="gap: 6px">
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="l.page === 0" (click)="loadLogs(l.page - 1)">Précédent</button>
                <span>Page {{ l.page + 1 }} / {{ pages(l) }}</span>
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="l.page + 1 >= pages(l)" (click)="loadLogs(l.page + 1)">Suivant</button>
              </span>
            </div>
          } @else { <div class="loading sk"><span class="spin"></span>Chargement…</div> }
        </section>

        <div class="grid2">
          <section class="card" aria-labelledby="h-prices">
            <div class="card-h"><h2 class="h16" id="h-prices">Prix (versions)</h2>
              <button class="btn btn-ghost btn-sm" type="button" (click)="newPrice()"><svg nrIcon="plus"></svg>Nouveau prix</button></div>
            <p class="c11 c-sec">Un nouveau prix compte à partir de maintenant ; les coûts passés gardent le prix de leur jour.</p>
            <div class="tbl-box"><table class="tbl">
              <thead><tr><th scope="col">Fournisseur · modèle</th><th scope="col">Prix</th><th scope="col">Depuis</th><th scope="col">Source</th></tr></thead>
              <tbody>
                @for (p of prices(); track p.id) {
                  <tr [class.c-sec]="p.validTo"><td><bdi class="mono">{{ p.provider }} · {{ p.model }}</bdi></td><td>{{ priceText(p) }}</td>
                    <td>{{ at(p.validFrom) }}{{ p.validTo ? ' → ' + at(p.validTo) : '' }}</td><td class="c11"><bdi>{{ p.source }}</bdi></td></tr>
                }
              </tbody>
            </table></div>
          </section>

          <section class="card" aria-labelledby="h-limits">
            <div class="card-h"><h2 class="h16" id="h-limits">Limites</h2>
              <button class="btn btn-ghost btn-sm" type="button" (click)="newLimit()"><svg nrIcon="plus"></svg>Ajouter</button></div>
            <p class="c11 c-sec">« Fournisseur » : une limite publiée par lui, avec sa source. « Interne » : un seuil à nous. Rien d’inventé.</p>
            @for (l of limits(); track l.id) {
              <div class="lrow tight">
                <span class="grow col" style="gap: 2px; min-width: 0">
                  <b class="t13"><bdi>{{ l.provider }}</bdi> · {{ l.metric }} : {{ count(l.value) }} / {{ periodOf(l.period) }}</b>
                  <span class="c11 c-sec">{{ l.scope === 'provider' ? 'Limite du fournisseur' : 'Seuil interne' }}{{ l.used != null ? ' · utilisé : ' + count(l.used) : '' }}
                    @if (l.source) { · <a [href]="l.source" target="_blank" rel="noopener">source</a> }</span>
                  @if (l.used != null && l.value && l.used / l.value >= 0.8) { <span class="badge bd-w">Proche de la limite</span> }
                </span>
                <button class="ib ib-ghost ib-sm" type="button" (click)="deleteLimit(l)" [attr.aria-label]="'Supprimer la limite ' + l.metric"><svg nrIcon="trash"></svg></button>
              </div>
            } @empty { <p class="b13 c-sec">Aucune limite.</p> }
          </section>
        </div>
      }
    </main>

    @if (priceForm(); as p) {
      <nr-modal title="Nouveau prix" (closed)="priceForm.set(null)">
        <form class="col" (ngSubmit)="savePrice(p)">
          <div class="row">
            <label class="field grow"><span class="lbl">Fournisseur</span><span class="input"><input name="provider" [(ngModel)]="p.provider" required maxlength="60"></span></label>
            <label class="field grow"><span class="lbl">Modèle</span><span class="input"><input class="mono" name="model" [(ngModel)]="p.model" required maxlength="120"></span></label>
          </div>
          <label class="field"><span class="lbl">Unité</span><span class="sel"><select name="unit" [(ngModel)]="p.unit">
            <option value="token">Jetons (prix par million)</option><option value="character">Caractère</option><option value="second">Seconde</option>
            <option value="request">Requête</option><option value="result">Résultat</option></select><svg nrIcon="chevron-down"></svg></span></label>
          @if (p.unit === 'token') {
            <div class="row">
              <label class="field grow"><span class="lbl">Entrée $ / 1M</span><span class="input"><input type="number" min="0" step="any" name="in" [(ngModel)]="p.inputPer1m" required></span></label>
              <label class="field grow"><span class="lbl">Sortie $ / 1M</span><span class="input"><input type="number" min="0" step="any" name="out" [(ngModel)]="p.outputPer1m" required></span></label>
              <label class="field grow"><span class="lbl">Cache $ / 1M</span><span class="input"><input type="number" min="0" step="any" name="cached" [(ngModel)]="p.cachedPer1m"></span></label>
            </div>
          } @else {
            <label class="field"><span class="lbl">Prix par unité ($)</span><span class="input"><input type="number" min="0" step="any" name="unitPrice" [(ngModel)]="p.unitPrice" required></span></label>
          }
          <label class="field"><span class="lbl">Source</span><span class="input"><input name="source" [(ngModel)]="p.source" required maxlength="300" placeholder="https://… (page des prix)"></span></label>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="priceForm.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button>
          </div>
        </form>
      </nr-modal>
    }

    @if (limitForm(); as l) {
      <nr-modal title="Nouvelle limite" (closed)="limitForm.set(null)">
        <form class="col" (ngSubmit)="saveLimit(l)">
          <label class="field"><span class="lbl">Type</span><span class="sel"><select name="scope" [(ngModel)]="l.scope">
            <option value="internal">Seuil interne</option><option value="provider">Limite publiée par le fournisseur</option></select><svg nrIcon="chevron-down"></svg></span></label>
          <div class="row">
            <label class="field grow"><span class="lbl">Fournisseur</span><span class="input"><input name="provider" [(ngModel)]="l.provider" required maxlength="60"></span></label>
            <label class="field grow"><span class="lbl">Mesure</span><span class="input"><input name="metric" [(ngModel)]="l.metric" required maxlength="80" placeholder="requests, tokens, cost_usd…"></span></label>
          </div>
          <div class="row">
            <label class="field grow"><span class="lbl">Valeur</span><span class="input"><input type="number" min="0" step="any" name="value" [(ngModel)]="l.value" required></span></label>
            <label class="field grow"><span class="lbl">Par</span><span class="sel"><select name="period" [(ngModel)]="l.period">
              <option value="minute">minute</option><option value="hour">heure</option><option value="day">jour</option><option value="month">mois</option><option value="total">au total</option></select><svg nrIcon="chevron-down"></svg></span></label>
          </div>
          <label class="field"><span class="lbl">Source{{ l.scope === 'provider' ? ' (obligatoire, https)' : '' }}</span>
            <span class="input"><input name="source" [(ngModel)]="l.source" [required]="l.scope === 'provider'" maxlength="300"></span></label>
          <label class="field"><span class="lbl">Note</span><span class="input"><input name="note" [(ngModel)]="l.note" maxlength="300"></span></label>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="limitForm.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button>
          </div>
        </form>
      </nr-modal>
    }

    @if (targetForm(); as g) {
      <nr-modal title="Objectif par entretien" (closed)="targetForm.set(null)">
        <form class="col" (ngSubmit)="saveTarget(g)">
          <label class="field"><span class="lbl">Coût visé par entretien terminé ($)</span>
            <span class="input"><input type="number" min="0" step="any" name="target" [(ngModel)]="g.target"></span>
            <span class="hint">Vide : pas d’objectif. Une alerte s’affiche si la moyenne le dépasse.</span></label>
          <label class="field"><span class="lbl">Abandonné après (heures sans rien)</span>
            <span class="input"><input type="number" min="1" max="720" name="hours" [(ngModel)]="g.hours" required></span></label>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="targetForm.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button>
          </div>
        </form>
      </nr-modal>
    }
  `,
  styles: `
    .filters { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 10px; align-items: end; margin-block-end: 16px; }
    .kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 12px; margin-block-end: 16px; }
    .kpi { display: flex; flex-direction: column; gap: 4px; }
    .kpi.warn b { color: var(--text-warning); }
    .grid2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 420px), 1fr)); gap: 16px; margin-block-end: 16px; }
    section.card { min-width: 0; margin-block-end: 16px; }
    .grid2 > section.card { margin-block-end: 0; }
    .chart { inline-size: 100%; block-size: 140px; }
    .chart rect { fill: var(--bg-accent); }
    .chart rect.fail { fill: var(--text-warning); }
    .chart .axis { stroke: var(--border-default); }
    .ivs { display: grid; grid-template-columns: repeat(2, 1fr); gap: 10px; }
    .ivs > span { display: flex; flex-direction: column; }
    .n { text-align: end; font-variant-numeric: tabular-nums; white-space: nowrap; }
    tr.bad td { background: color-mix(in srgb, var(--bg-danger) 30%, transparent); }
    .c-danger { color: var(--text-danger); }
  `,
})
export class AdminUsage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  protected f: Filters = AdminUsage.empty();
  private applied: Filters = AdminUsage.empty();
  protected readonly data = signal<Summary | null>(null);
  protected readonly error = signal('');
  protected readonly logs = signal<LogPage | null>(null);
  protected readonly session = signal<string | null>(null);
  protected readonly sort = signal<'recent' | 'cost'>('recent');
  protected readonly prices = signal<Price[]>([]);
  protected readonly limits = signal<Limit[]>([]);
  protected readonly busy = signal(false);
  protected readonly formError = signal('');
  protected readonly priceForm = signal<{ provider: string; model: string; unit: string; inputPer1m: number | null; outputPer1m: number | null; cachedPer1m: number | null; unitPrice: number | null; source: string } | null>(null);
  protected readonly limitForm = signal<{ scope: 'provider' | 'internal'; provider: string; metric: string; value: number | null; period: string; source: string; note: string } | null>(null);
  protected readonly targetForm = signal<{ target: number | null; hours: number } | null>(null);
  protected readonly chartW = 600;

  protected readonly selects: { key: keyof Filters; label: string }[] = [
    { key: 'provider', label: 'Fournisseur' }, { key: 'model', label: 'Modèle' }, { key: 'feature', label: 'Fonction' },
    { key: 'kind', label: 'Type' }, { key: 'status', label: 'État' }, { key: 'language', label: 'Langue' },
    { key: 'interviewType', label: 'Entretien' }, { key: 'mode', label: 'Mode' },
  ];

  protected readonly maxDay = computed(() => Math.max(0, ...(this.data()?.days ?? []).map((d) => Number(d.costUsd))));
  protected readonly bars = computed(() => {
    const days = this.data()?.days ?? [];
    const max = this.maxDay() || 1;
    const step = this.chartW / Math.max(1, days.length);
    const w = Math.max(1, step * 0.7);
    return days.map((d, i) => {
      const h = Number(d.costUsd) > 0 ? Math.max(2, (Number(d.costUsd) / max) * 110) : 0;
      return { day: d.day, x: i * step + (step - w) / 2, y: 120 - h, w, h, cost: Number(d.costUsd), requests: d.requests, failed: d.failed };
    });
  });
  protected readonly groups = computed(() => {
    const d = this.data();
    if (!d) return [];
    return [
      { title: 'Par fournisseur', col: 'Fournisseur', rows: d.byProvider, kind: false },
      { title: 'Par modèle', col: 'Modèle', rows: d.byModel, kind: false },
      { title: 'Par fonction', col: 'Fonction', rows: d.byFeature, kind: false },
      { title: 'Par type', col: 'Type', rows: d.byKind, kind: true },
    ];
  });

  constructor() {
    void this.load();
  }

  private static empty(): Filters {
    const now = new Date();
    return { from: iso(new Date(now.getTime() - 29 * 86_400_000)), to: iso(now), provider: '', model: '', feature: '', kind: '', status: '', language: '', interviewType: '', mode: '' };
  }

  private params(extra: Params = {}): Params {
    const p: Params = {};
    for (const [k, v] of Object.entries(this.applied)) if (v) p[k] = v;
    return { ...p, ...extra };
  }

  protected options(key: keyof Filters): { v: string; t: string }[] {
    const c = this.data()?.choices ?? {};
    switch (key) {
      case 'kind': return Object.entries(KIND).map(([v, t]) => ({ v, t }));
      case 'status': return [{ v: 'ok', t: 'Réussies' }, { v: 'failed', t: 'En échec' }, { v: 'incomplete', t: 'Incomplètes' }];
      case 'interviewType': return [{ v: 'practice', t: 'Entraînement seul' }, { v: 'coach', t: 'Avec un coach' }];
      case 'mode': return [{ v: 'written', t: 'Écrit' }, { v: 'oral', t: 'Oral' }, { v: 'call', t: 'Appel' }];
      default: return (c[key] ?? []).map((v) => ({ v, t: v }));
    }
  }

  protected csv(): string {
    const q = new URLSearchParams(this.params() as Record<string, string>).toString();
    return '/api/ai/admin/usage/export.csv' + (q ? '?' + q : '');
  }

  async load(): Promise<void> {
    this.error.set('');
    try {
      const [summary, prices, limits] = await Promise.all([
        this.api.get<Summary>('/api/ai/admin/usage/summary', this.params()),
        this.api.get<Price[]>('/api/ai/admin/usage/prices'),
        this.api.get<Limit[]>('/api/ai/admin/usage/limits'),
      ]);
      this.data.set(summary);
      this.prices.set(prices);
      this.limits.set(limits);
      await this.loadLogs(0);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async loadLogs(page: number): Promise<void> {
    try {
      this.logs.set(await this.api.get<LogPage>('/api/ai/admin/usage/logs',
        this.params({ page, size: 25, sort: this.sort(), session: this.session() ?? undefined })));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected apply(): void {
    this.applied = { ...this.f };
    void this.load();
  }

  protected reset(): void {
    this.f = AdminUsage.empty();
    this.session.set(null);
    this.apply();
  }

  protected showSession(id: string | null): void {
    this.session.set(id);
    void this.loadLogs(0);
    if (id) document.getElementById('h-logs')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  protected usd(v: number | null | undefined): string { return money.format(Number(v ?? 0)); }
  protected count(v: number | null | undefined): string { return int.format(Math.round(Number(v ?? 0))); }
  protected pct(a: number, b: number): string { return b ? Math.round((a / b) * 100) + ' %' : '0 %'; }
  protected at(v: string): string { return when.format(new Date(v)); }
  protected kindOf(k: string): string { return KIND[k] ?? k; }
  protected why(k: string | null): string { return k ? (WHY[k] ?? k) : 'incomplète'; }
  protected statusOf(s: string): string { return STATUS[s] ?? s; }
  protected periodOf(p: string): string { return PERIOD[p] ?? p; }
  protected pages(l: LogPage): number { return Math.max(1, Math.ceil(l.total / l.size)); }

  protected priceText(p: Price): string {
    if (p.unit === 'token') {
      const cached = p.cachedPer1m != null ? ` · cache ${this.usd(p.cachedPer1m)}` : '';
      return `entrée ${this.usd(p.inputPer1m)} · sortie ${this.usd(p.outputPer1m)}${cached} $ / 1M`;
    }
    return `${this.usd(p.unitPrice)} $ / ${p.unit}`;
  }

  protected newPrice(): void {
    this.formError.set('');
    this.priceForm.set({ provider: '', model: '', unit: 'token', inputPer1m: 0, outputPer1m: 0, cachedPer1m: null, unitPrice: null, source: '' });
  }

  protected async savePrice(p: NonNullable<ReturnType<typeof this.priceForm>>): Promise<void> {
    const num = (v: unknown) => (v === null || v === '' || v === undefined ? null : Number(v));
    const body = p.unit === 'token'
      ? { ...p, inputPer1m: num(p.inputPer1m), outputPer1m: num(p.outputPer1m), cachedPer1m: num(p.cachedPer1m), unitPrice: null }
      : { ...p, inputPer1m: null, outputPer1m: null, cachedPer1m: null, unitPrice: num(p.unitPrice) };
    await this.submit(async () => {
      await this.api.post('/api/ai/admin/usage/prices', { ...body, provider: p.provider.trim(), model: p.model.trim(), source: p.source.trim() });
      this.priceForm.set(null);
      this.toast.ok('Prix enregistré. Il compte à partir de maintenant.');
    });
  }

  protected newLimit(): void {
    this.formError.set('');
    this.limitForm.set({ scope: 'internal', provider: '', metric: 'requests', value: null, period: 'day', source: '', note: '' });
  }

  protected async saveLimit(l: NonNullable<ReturnType<typeof this.limitForm>>): Promise<void> {
    await this.submit(async () => {
      await this.api.post('/api/ai/admin/usage/limits', { ...l, value: Number(l.value), source: l.source.trim() || null, note: l.note.trim() || null });
      this.limitForm.set(null);
      this.toast.ok('Limite enregistrée.');
    });
  }

  protected async deleteLimit(l: Limit): Promise<void> {
    try {
      await this.api.delete(`/api/ai/admin/usage/limits/${l.id}`);
      this.toast.ok('Limite supprimée.');
      this.limits.set(await this.api.get<Limit[]>('/api/ai/admin/usage/limits'));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected editTarget(iv: Interviews): void {
    this.formError.set('');
    this.targetForm.set({ target: iv.targetUsd, hours: iv.abandonAfterHours });
  }

  protected async saveTarget(g: { target: number | null; hours: number }): Promise<void> {
    await this.submit(async () => {
      const s = await this.api.get<{ settings: AiSettings }>('/api/ai/admin/overview');
      const target = g.target === null || (g.target as unknown) === '' ? null : Number(g.target);
      await this.api.put('/api/ai/admin/settings', {
        dailyCallsPerUser: s.settings.dailyCallsPerUser, monthlyBudgetUsd: s.settings.monthlyBudgetUsd,
        targetCostPerInterviewUsd: target, setTarget: true, abandonAfterHours: Number(g.hours),
      });
      this.targetForm.set(null);
      this.toast.ok('Objectif enregistré.');
    });
  }

  private async submit(work: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.formError.set('');
    try {
      await work();
      await this.load();
    } catch (e) {
      const fields = Object.values((e as ApiError).fields ?? {});
      this.formError.set(fields.length ? fields.join(' ') : messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
