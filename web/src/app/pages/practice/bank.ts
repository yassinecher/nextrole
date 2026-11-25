import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDayShort } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { Kind, KIND_LABEL, KINDS, PracticeTabs, score, Session } from './common';
import { pageOf, Pager } from '../../core/pager';

interface Asked { id: string; kind: Kind; text: string; expects: string | null; sessionTitle: string; source: string; answeredAt: string | null; score: number | null }
interface Mine { id: string; kind: Kind; text: string; expects: string | null; createdAt: string }
interface Row { key: string; id: string; mine: boolean; kind: Kind; text: string; source: string; answeredAt: string | null; score: number | null }

/** S37: every question of the sessions and the candidate's own; pick some for a new session. */
@Component({
  selector: 'nr-practice-bank',
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm, PracticeTabs, Pager],
  template: `
    <main class="main">
      <nr-practice-tabs />
      <div class="ph">
        <div class="hd"><h1 class="d28">Banque de questions</h1>
          <p class="b13 c-sec">Toutes les questions de vos séances, et celles que vous ajoutez. Choisissez-en quelques-unes pour une séance.</p></div>
        <div class="row wrap">
          <button class="btn btn-secondary" type="button" (click)="openAdd()"><svg nrIcon="plus"></svg>Ajouter une question</button>
          <button class="btn btn-primary" type="button" [disabled]="!picked().size || busy()" (click)="practise()">
            <svg nrIcon="play"></svg>{{ busy() ? 'Préparation…' : 'S’entraîner sur la sélection (' + picked().size + ')' }}</button>
        </div>
      </div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}@if (needsPass()) { <a class="c11s" routerLink="/app/pass"> Voir les pass</a> }</div>
      }
      <div class="card">
        <div class="row wrap" role="group" aria-label="Type de question">
          <button type="button" class="chip" [class.static]="kind() !== 'all'" [attr.aria-pressed]="kind() === 'all'" (click)="kind.set('all')">Toutes {{ rows().length }}</button>
          @for (k of kinds; track k) {
            @if (count(k)) {
              <button type="button" class="chip" [class.static]="kind() !== k" [attr.aria-pressed]="kind() === k" (click)="kind.set(k)">{{ kindLabel[k] }} {{ count(k) }}</button>
            }
          }
        </div>
        <div class="row wrap">
          <label class="field"><span class="lbl">Source</span><span class="sel"><select [ngModel]="source()" (ngModelChange)="source.set($event)">
            <option value="all">Toutes les sources</option>
            @for (s of sources(); track s) { <option [value]="s">{{ s }}</option> }
          </select><svg nrIcon="chevron-down"></svg></span></label>
          <label class="field"><span class="lbl">Statut</span><span class="sel"><select [ngModel]="status()" (ngModelChange)="status.set($event)">
            <option value="all">Tous les statuts</option><option value="done">répondue, avec avis</option><option value="redo">à refaire</option><option value="todo">pas encore de réponse</option>
          </select><svg nrIcon="chevron-down"></svg></span></label>
        </div>
      </div>
      <section class="card" aria-label="Questions">
        @if (!loaded()) {
          <div class="loading"><span class="spin"></span>Chargement…</div>
        } @else if (!visible().length) {
          <p class="b13 c-sec">Aucune question ici. Faites une séance ou ajoutez vos propres questions.</p>
        } @else {
          <div class="tbl-box">
            <table class="tbl">
              <thead><tr><th scope="col">Choisir</th><th scope="col">Question</th><th scope="col">Source</th><th scope="col">Dernière réponse</th><th scope="col">Avis</th><th scope="col">Statut</th></tr></thead>
              <tbody>
                @for (r of pageOf(visible(), pgBank(), 20); track r.key) {
                  <tr>
                    <td><input type="checkbox" [checked]="picked().has(r.key)" (change)="toggle(r.key)" [attr.aria-label]="'Choisir : ' + r.text"></td>
                    <td class="wr"><span class="col" style="gap: 2px"><span class="c11 c-sec">{{ kindLabel[r.kind] }}</span><b class="t13">{{ r.text }}</b></span></td>
                    <td>{{ r.source }}</td>
                    <td>{{ r.answeredAt ? dayShort(r.answeredAt) : '—' }}</td>
                    <td>{{ score(r.score) }}</td>
                    <td><span class="row">{{ statusLabel(r) }}
                      @if (r.mine) { <button class="ib ib-ghost ib-sm" type="button" (click)="remove(r)" [attr.aria-label]="'Supprimer : ' + r.text"><svg nrIcon="trash"></svg></button> }</span></td>
                  </tr>
                }
              </tbody>
            </table>
                <nr-pager [total]="visible().length" [size]="20" [(page)]="pgBank" label="Pages des questions" />
          </div>
          <p class="c11 c-sec">« À refaire » : un avis moyen sous 3 sur 5. Une séance reprend au plus 12 questions.</p>
        }
      </section>
    </main>

    @if (adding()) {
      <nr-modal title="Ajouter une question" (closed)="adding.set(false)">
        <form class="col" (ngSubmit)="add()">
          <label class="field"><span class="lbl">Type</span><span class="sel"><select name="kind" [(ngModel)]="newKind">
            @for (k of kinds; track k) { <option [value]="k">{{ kindLabel[k] }}</option> }
          </select><svg nrIcon="chevron-down"></svg></span></label>
          <label class="field"><span class="lbl">Question</span><span class="input area"><textarea name="text" rows="3" maxlength="600" [(ngModel)]="newText" required
            placeholder="Par exemple : Comment testez-vous une API Node.js ?"></textarea></span></label>
          <label class="field"><span class="lbl">Ce qu’on attend d’une bonne réponse (facultatif)</span><span class="input area"><textarea name="expects" rows="2" maxlength="600" [(ngModel)]="newExpects"></textarea></span></label>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="adding.set(false)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="newText.trim().length < 5">Ajouter</button>
          </div>
        </form>
      </nr-modal>
    }
    <nr-confirm [(ask)]="ask" />
  `,
})
export class PracticeBank {
  protected readonly pgBank = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  protected readonly rows = signal<Row[]>([]);
  protected readonly loaded = signal(false);
  protected readonly error = signal('');
  protected readonly needsPass = signal(false);
  protected readonly busy = signal(false);
  protected readonly kind = signal<Kind | 'all'>('all');
  protected readonly source = signal('all');
  protected readonly status = signal('all');
  protected readonly picked = signal(new Set<string>());
  protected readonly adding = signal(false);
  protected readonly formError = signal('');
  protected readonly ask = signal<Ask | null>(null);
  protected newKind: Kind = 'technical';
  protected newText = '';
  protected newExpects = '';

  protected readonly kinds = KINDS;
  protected readonly kindLabel = KIND_LABEL;
  protected readonly dayShort = fmtDayShort;
  protected readonly score = score;

  protected readonly sources = computed(() => [...new Set(this.rows().map((r) => r.source))]);
  protected readonly visible = computed(() => this.rows().filter((r) =>
    (this.kind() === 'all' || r.kind === this.kind())
    && (this.source() === 'all' || r.source === this.source())
    && (this.status() === 'all' || this.statusOf(r) === this.status())));

  constructor() {
    const type = inject(ActivatedRoute).snapshot.queryParamMap.get('type');
    if (type && (KINDS as string[]).includes(type)) this.kind.set(type as Kind);
    void this.load();
  }

  protected count(k: Kind): number {
    return this.rows().filter((r) => r.kind === k).length;
  }

  private statusOf(r: Row): 'done' | 'redo' | 'todo' {
    if (!r.answeredAt) return 'todo';
    return r.score != null && r.score < 3 ? 'redo' : 'done';
  }

  protected statusLabel(r: Row): string {
    return { done: 'répondue, avec avis', redo: 'à refaire', todo: 'pas encore de réponse' }[this.statusOf(r)];
  }

  private async load(): Promise<void> {
    try {
      const data = await this.api.get<{ asked: Asked[]; mine: Mine[] }>('/api/coach/practice/bank');
      this.rows.set([
        ...data.asked.map((a) => ({ key: 'q:' + a.id, id: a.id, mine: false, kind: a.kind, text: a.text, source: a.sessionTitle, answeredAt: a.answeredAt, score: a.score })),
        ...data.mine.map((m) => ({ key: 'b:' + m.id, id: m.id, mine: true, kind: m.kind, text: m.text, source: 'Ma question', answeredAt: null, score: null })),
      ]);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.loaded.set(true);
    }
  }

  protected toggle(key: string): void {
    const next = new Set(this.picked());
    if (!next.delete(key)) {
      if (next.size >= 12) {
        this.toast.error('12 questions au plus par séance.');
        return;
      }
      next.add(key);
    }
    this.picked.set(next);
  }

  protected async practise(): Promise<void> {
    const keys = [...this.picked()];
    this.busy.set(true);
    this.error.set('');
    this.needsPass.set(false);
    try {
      const session = await this.api.post<Session>('/api/coach/practice/sessions', {
        source: 'bank',
        questionIds: keys.filter((k) => k.startsWith('q:')).map((k) => k.slice(2)),
        bankIds: keys.filter((k) => k.startsWith('b:')).map((k) => k.slice(2)),
      });
      await this.router.navigate(['/app/entrainement/seances', session.id]);
    } catch (e) {
      this.error.set(messageOf(e));
      this.needsPass.set((e as ApiError).code === 'pass_required');
    } finally {
      this.busy.set(false);
    }
  }

  protected openAdd(): void {
    this.newText = '';
    this.newExpects = '';
    this.formError.set('');
    this.adding.set(true);
  }

  protected async add(): Promise<void> {
    try {
      await this.api.post('/api/coach/practice/bank', { kind: this.newKind, text: this.newText.trim(), expects: this.newExpects.trim() || null });
      this.adding.set(false);
      this.toast.ok('Question ajoutée.');
      await this.load();
    } catch (e) {
      this.formError.set(messageOf(e));
    }
  }

  protected remove(r: Row): void {
    this.ask.set({
      title: 'Supprimer cette question ?', text: r.text, confirm: 'Supprimer', danger: true,
      run: async () => {
        await this.api.delete(`/api/coach/practice/bank/${r.id}`);
        const next = new Set(this.picked());
        next.delete(r.key);
        this.picked.set(next);
        await this.load();
      },
    });
  }
}
