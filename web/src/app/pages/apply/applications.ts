import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDay, fmtDayShort, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { Card, Detail, ListView, NEXT_LABEL, STAGE_LABEL, STAGES, Stage } from './model';
import { API as AUTO_API, Item as AutoItemView } from './auto-model';

type View = 'board' | 'list';
type Sort = 'next' | 'recent' | 'company' | 'dated';

const COLUMNS: { title: string; stages: Stage[]; empty: string }[] = [
  { title: 'À envoyer', stages: ['to_send'], empty: 'Ajoutez une offre pour commencer.' },
  { title: 'Envoyées', stages: ['sent'], empty: 'Rien pour l’instant.' },
  { title: 'Entretiens', stages: ['interview'], empty: 'Rien pour l’instant.' },
  { title: 'Propositions reçues', stages: ['offer'], empty: 'Rien pour l’instant.' },
  { title: 'Terminées', stages: ['rejected', 'dropped'], empty: 'Rien pour l’instant.' },
];

/** S07 (board) and S31 (list): every application, its stage and its next step. Nothing is sent from here. */
@Component({
  selector: 'nr-applications',
  imports: [FormsModule, RouterLink, Icon, Modal],
  styleUrls: ['../../../design/boards/S07-applications.css', '../../../design/boards/S31-applications-list.css'],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Mes candidatures</h1>
          <p class="b13 c-sec">Un CV et une lettre pour chaque offre. Rien n’est envoyé sans votre accord.</p>
        </div>
        <div class="row wrap" style="gap: 8px">
          <div class="seg" role="group" aria-label="Affichage">
            <button type="button" [class.is-active]="view() === 'board'" (click)="setView('board')"><svg nrIcon="kanban" class="ic-12"></svg>Tableau</button>
            <button type="button" [class.is-active]="view() === 'list'" (click)="setView('list')"><svg nrIcon="list" class="ic-12"></svg>Liste</button>
          </div>
          <a class="btn btn-secondary" routerLink="/app/offres"><svg nrIcon="search"></svg>Trouver des offres</a>
          <a class="btn btn-secondary" routerLink="/app/candidatures/auto"><svg nrIcon="send"></svg>Candidatures automatiques</a>
          <button class="btn btn-primary" type="button" (click)="adding.set(true)"><svg nrIcon="plus"></svg>Ajouter une offre</button>
        </div>
      </div>

      @if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      }
      @if (data(); as d) {
        @if (d.cvVersion === null) {
          <div class="callout warn" role="note"><svg nrIcon="info"></svg>
            <span>Le CV d’une offre et la lettre sont tirés de votre CV. <a routerLink="/app/profil/cv">Créez d’abord votre CV</a>.</span></div>
        }
        <div class="grid4">
          <div class="metric"><span class="c11 c-sec">En cours</span><b class="d28">{{ d.stats.active }}</b>
            <span class="c11 c-sec">{{ d.stats.toSend }} à envoyer · {{ plural(d.stats.sent, 'envoyée', 'envoyées') }} · {{ plural(d.stats.interviews, 'entretien', 'entretiens') }}</span></div>
          <div class="metric"><span class="c11 c-sec">Envoyées en tout</span><b class="d28">{{ d.stats.sentTotal }}</b>
            <span class="c11 c-sec">@if (firstSent(); as f) { Depuis le {{ fmtDay(f) }} } @else { Aucune pour l’instant }</span></div>
          <div class="metric"><span class="c11 c-sec">Réponses reçues</span><b class="d28">{{ d.stats.answers }}</b>
            <span class="c11 c-sec">Sur {{ plural(d.stats.sentTotal, 'envoyée', 'envoyées') }} · {{ d.stats.rejected }} refus</span></div>
          <div class="metric"><span class="c11 c-sec">Prochaine étape</span>
            @if (nextOne(); as n) {
              <b class="h16" style="font-size: 16px">{{ fmtDay(n.nextAt) }}</b>
              <span class="c11 c-sec">{{ NEXT_LABEL[n.nextKind!] }} · {{ n.company || n.title }}</span>
            } @else {
              <b class="d28">–</b><span class="c11 c-sec">Aucune étape datée</span>
            }
          </div>
        </div>

        @if (view() === 'board') {
          <div class="board" role="list" aria-label="Candidatures par étape">
            @for (col of columns; track col.title) {
              <section class="bcol" role="listitem" [attr.aria-label]="col.title">
                <h2 class="t13"><span>{{ col.title }}</span><span class="badge bd-n">{{ inColumn(col.stages).length }}</span></h2>
                @for (c of inColumn(col.stages); track c.id) {
                  <article class="oc" [class.is-hot]="c.stage === 'interview' || c.stage === 'offer'" [class.is-closed]="c.stage === 'rejected' || c.stage === 'dropped'">
                    <a [routerLink]="['/app/candidatures', c.id]"><b class="t13">{{ c.title }}</b></a>
                    <span class="c11 c-sec">{{ place(c) }}</span>
                    <span class="row wrap" style="gap: 4px">
                      <span class="badge" [class.bd-s]="c.hasCv && !c.cvStale" [class.bd-w]="c.cvStale" [class.bd-n]="!c.hasCv">CV{{ c.cvStale ? ' à refaire' : '' }}</span>
                      <span class="badge" [class.bd-s]="c.hasLetter" [class.bd-n]="!c.hasLetter">Lettre</span>
                      @if (gmail()[c.id]; as g) { <span class="badge" [class.bd-s]="g.status === 'sent' || g.status === 'planned'" [class.bd-w]="g.status === 'review' || g.status === 'failed'" [attr.title]="'Envoi avec votre Gmail'"><svg nrIcon="mail" class="ic-12"></svg>{{ gmailLabel(g) }}</span> }
                    </span>
                    @if (c.nextAt) {
                      <span class="c11"><svg nrIcon="calendar" class="ic-12"></svg> {{ NEXT_LABEL[c.nextKind!] }} · {{ fmtDayShort(c.nextAt) }}</span>
                    } @else {
                      <span class="c11 c-sec">Ajoutée le {{ fmtDayShort(c.createdAt) }}</span>
                    }
                    <label class="sel sm" style="margin-top: 2px">
                      <span class="sr-only">Étape</span>
                      <select [ngModel]="c.stage" (ngModelChange)="move(c, $event)" [attr.aria-label]="'Étape de ' + c.title">
                        @for (s of stages; track s.v) { <option [value]="s.v">{{ s.label }}</option> }
                      </select>
                      <svg nrIcon="chevron-down" class="ic"></svg>
                    </label>
                  </article>
                } @empty {
                  <p class="empty-col c11 c-sec">{{ col.empty }}</p>
                }
              </section>
            }
          </div>
        } @else {
          <div class="row wrap fb" style="gap: 8px">
            <label class="sel"><span class="sr-only">Étape</span>
              <select [(ngModel)]="stageFilter" aria-label="Filtrer par étape">
                <option value="">Toutes les étapes</option>
                @for (s of stages; track s.v) { <option [value]="s.v">{{ s.label }}</option> }
              </select><svg nrIcon="chevron-down" class="ic"></svg></label>
            <label class="sel"><span class="sr-only">Ville</span>
              <select [(ngModel)]="cityFilter" aria-label="Filtrer par ville">
                <option value="">Toutes les villes</option>
                @for (c of cities(); track c) { <option [value]="c">{{ c }}</option> }
              </select><svg nrIcon="chevron-down" class="ic"></svg></label>
            <label class="sel"><span class="sr-only">Tri</span>
              <select [(ngModel)]="sort" aria-label="Trier">
                <option value="next">Prochaine étape d’abord</option>
                <option value="recent">Ajoutées récemment</option>
                <option value="company">Entreprise, de A à Z</option>
                <option value="dated">Avec une étape datée</option>
              </select><svg nrIcon="chevron-down" class="ic"></svg></label>
          </div>
          <div class="tbl-box">
            <table class="tbl">
              <thead><tr><th>Poste et entreprise</th><th>Étape</th><th>Prochaine étape</th><th>CV</th><th>Lettre</th><th>Ajoutée le</th><th><span class="sr-only">Ouvrir</span></th></tr></thead>
              <tbody>
                @for (c of rows(); track c.id) {
                  <tr [class.closed]="c.stage === 'rejected' || c.stage === 'dropped'">
                    <td class="wr"><b>{{ c.title }}</b><br><span class="c11 c-sec">{{ place(c) }}</span></td>
                    <td>{{ STAGE_LABEL[c.stage] }}</td>
                    <td>
                      @if (c.nextAt) {
                        <span class="due" [class.soon]="soon(c.nextAt)"><b>{{ fmtDayShort(c.nextAt) }}</b> <span>{{ NEXT_LABEL[c.nextKind!] }}</span></span>
                      } @else if (c.stage === 'sent' || c.stage === 'interview') {
                        <span class="c-sec">Étape à préciser</span>
                      } @else { <span class="c-sec">–</span> }
                    </td>
                    <td>@if (!c.hasCv) { <span class="c-sec">–</span> } @else if (c.cvStale) { <span class="c-warn">À mettre à jour</span> } @else { <span class="ok">Prêt</span> }</td>
                    <td>@if (c.hasLetter) { <span class="ok">{{ c.letterEdited ? 'Relue' : 'Prête' }}</span> } @else { <span class="c-sec">–</span> }</td>
                    <td>{{ fmtDayShort(c.createdAt) }}</td>
                    <td><a class="btn btn-ghost btn-sm" [routerLink]="['/app/candidatures', c.id]">Ouvrir<svg nrIcon="arrow-right"></svg></a></td>
                  </tr>
                } @empty {
                  <tr><td colspan="7" class="c-sec">Aucune candidature ne correspond.</td></tr>
                }
              </tbody>
            </table>
          </div>
        }

        <section class="card" aria-labelledby="h-next">
          <h2 class="h16" id="h-next">Prochaines étapes</h2>
          @for (c of upcoming(); track c.id) {
            <div class="ns">
              <span class="t13"><b>{{ fmtDay(c.nextAt) }}</b></span>
              <span class="b13">{{ NEXT_LABEL[c.nextKind!] }} · {{ c.title }}<span class="c-sec"> · {{ c.company }}</span></span>
              <a class="btn btn-ghost btn-sm" [routerLink]="c.nextKind === 'interview' ? ['/app/candidatures', c.id, 'preparer'] : ['/app/candidatures', c.id, 'relance']">
                {{ c.nextKind === 'interview' ? 'Préparer' : 'Relancer' }}<svg nrIcon="arrow-right"></svg></a>
            </div>
          } @empty {
            <p class="b13 c-sec">Aucune étape datée. Après l’envoi, notez quand relancer : elle apparaîtra ici.</p>
          }
        </section>
      } @else if (!error()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>

    @if (adding()) {
      <nr-modal title="Ajouter une offre" [width]="640" (closed)="adding.set(false)">
        <form style="display: flex; flex-direction: column; gap: 14px" (ngSubmit)="add()">
          <label class="field"><span class="lbl">Texte de l’offre</span>
            <span class="input area"><textarea name="text" rows="10" [(ngModel)]="newText" maxlength="20000" required
              placeholder="Collez ici tout le texte de l’annonce : le poste, les missions, le profil demandé."></textarea></span>
            <span class="c11 c-sec">L’IA lit le poste, l’entreprise, la ville et les compétences demandées. Vous pourrez les corriger.</span></label>
          <label class="field"><span class="lbl">Lien de l’annonce (facultatif)</span>
            <span class="input"><input name="url" type="url" [(ngModel)]="newUrl" maxlength="600" placeholder="https://…"></span></label>
          @if (addError()) { <p class="callout danger" role="alert">{{ addError() }}</p> }
          <div class="row" style="justify-content: flex-end; gap: 8px">
            <button class="btn btn-ghost" type="button" (click)="adding.set(false)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy() || newText.trim().length < 60">
              @if (busy()) { <span class="spin"></span>Lecture de l’offre… } @else { Ajouter l’offre }</button>
          </div>
        </form>
      </nr-modal>
    }
  `,
})
export class Applications {
  protected readonly plural = plural;
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  protected readonly fmtDay = fmtDay;
  protected readonly fmtDayShort = fmtDayShort;
  protected readonly NEXT_LABEL = NEXT_LABEL;
  protected readonly STAGE_LABEL = STAGE_LABEL;
  protected readonly stages = STAGES;
  protected readonly columns = COLUMNS;

  protected readonly data = signal<ListView | null>(null);
  protected readonly error = signal('');
  protected readonly view = signal<View>(inject(ActivatedRoute).snapshot.queryParamMap.get('vue') === 'liste' ? 'list' : 'board');
  protected readonly adding = signal(false);
  protected readonly busy = signal(false);
  protected readonly addError = signal('');
  protected newText = '';
  protected newUrl = '';
  protected stageFilter = '';
  protected cityFilter = '';
  protected sort: Sort = 'next';

  protected readonly cities = computed(() => [...new Set((this.data()?.items ?? []).map((c) => c.city).filter(Boolean))].sort());
  protected readonly upcoming = computed(() => (this.data()?.items ?? [])
    .filter((c) => c.nextAt && !['rejected', 'dropped'].includes(c.stage))
    .sort((a, b) => a.nextAt!.localeCompare(b.nextAt!)).slice(0, 5));
  protected readonly nextOne = computed(() => this.upcoming()[0] ?? null);
  protected readonly firstSent = computed(() => (this.data()?.items ?? []).map((c) => c.sentAt).filter((s): s is string => !!s).sort()[0] ?? null);

  /** The mail of each application in the automatic queue: one offer, one CV, one letter, wherever it was started. */
  protected readonly gmail = signal<Record<string, AutoItemView>>({});

  protected gmailLabel(i: AutoItemView): string {
    return { review: i.channel === 'site' ? 'Sur le site' : 'À relire', planned: 'Prévue', sending: 'En envoi', sent: 'Envoyée', failed: 'À revoir', skipped: 'Passée' }[i.status];
  }

  private async loadGmail(): Promise<void> {
    try {
      const all = await this.api.get<AutoItemView[]>(`${AUTO_API}/items`);
      this.gmail.set(Object.fromEntries(all.filter((i) => i.applicationId).map((i) => [i.applicationId!, i])));
    } catch {
      // the board works without it
    }
  }

  constructor() {
    void this.load();
    void this.loadGmail();
  }

  protected async load(): Promise<void> {
    try {
      this.data.set(await this.api.get<ListView>('/api/career/applications'));
      this.error.set('');
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected setView(v: View): void {
    this.view.set(v);
    void this.router.navigate([], { queryParams: { vue: v === 'list' ? 'liste' : null }, replaceUrl: true });
  }

  protected inColumn(stages: Stage[]): Card[] {
    return (this.data()?.items ?? []).filter((c) => stages.includes(c.stage));
  }

  protected rows(): Card[] {
    let list = (this.data()?.items ?? []).filter((c) => (!this.stageFilter || c.stage === this.stageFilter) && (!this.cityFilter || c.city === this.cityFilter));
    switch (this.sort) {
      case 'recent': list = [...list].sort((a, b) => b.createdAt.localeCompare(a.createdAt)); break;
      case 'company': list = [...list].sort((a, b) => (a.company || a.title).localeCompare(b.company || b.title, 'fr')); break;
      case 'dated': list = list.filter((c) => c.nextAt); break;
      default: list = [...list].sort((a, b) => (a.nextAt ?? '9').localeCompare(b.nextAt ?? '9'));
    }
    return list;
  }

  protected place(c: Card): string {
    return [c.company, c.city].filter(Boolean).join(' · ') || (c.foundOn ? `Trouvée sur ${c.foundOn}` : 'Offre collée');
  }

  protected soon(iso: string): boolean {
    return new Date(iso).getTime() - Date.now() < 3 * 86400000;
  }

  protected async move(c: Card, stage: Stage): Promise<void> {
    try {
      await this.api.put(`/api/career/applications/${c.id}/stage`, { stage });
      this.toast.ok(`« ${c.title} » : ${STAGE_LABEL[stage]}`);
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
      await this.load();
    }
  }

  protected async add(): Promise<void> {
    this.busy.set(true);
    this.addError.set('');
    try {
      const d = await this.api.post<Detail>('/api/career/applications', { text: this.newText.trim(), url: this.newUrl.trim() || null });
      this.adding.set(false);
      this.newText = '';
      this.newUrl = '';
      void this.router.navigate(['/app/candidatures', d.id]);
    } catch (e) {
      this.addError.set(e instanceof ApiError && e.code === 'invalid' ? 'Vérifiez le lien : il doit commencer par https://' : messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
