import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDt, fmtRating } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { formatFacts, FormatView, Language, LANGUAGE_LABEL, LANGUAGES, SPECIALTIES, Specialty, SPECIALTY_LABEL } from '../coaching/common';

interface MyProfile {
  coach: { userId: string; status: string; job: string; headline: string | null; city: string | null; bio: string | null; languages: Language[]; specialties: Specialty[] };
  name: string; formats: FormatView[];
}
interface FormatDraft { id: string | null; title: string; description: string; minutes: number; sessions: number; price: number; active: boolean }

const STATUS: Record<string, { label: string; badge: string }> = {
  approved: { label: 'Profil validé, visible', badge: 'bd-s' },
  suspended: { label: 'Profil suspendu', badge: 'bd-w' },
  pending: { label: 'En cours de vérification', badge: 'bd-w' },
};

/** The coach's public profile (what S48 shows to the candidates) and, on its own page, what they can book: the programmes. */
@Component({
  selector: 'nr-pro-profile',
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm],
  template: `
    <main class="main">
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!profile()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let p = profile()!;
        <div class="ph">
          @if (programs) {
            <div class="hd"><h1 class="d28">Programmes</h1>
              <p class="b13 c-sec">Ce que les candidats peuvent réserver : une séance seule, ou un programme en plusieurs séances.</p></div>
            <button class="btn btn-primary" type="button" (click)="editFormat(null)"><svg nrIcon="plus"></svg>Nouveau programme</button>
          } @else {
            <div class="hd"><div class="row wrap" style="gap: 10px"><h1 class="d28">Mon profil public</h1>
                <span class="badge" [class]="status[p.coach.status]?.badge ?? 'bd-o'">{{ status[p.coach.status]?.label ?? p.coach.status }}</span></div>
              <p class="b13 c-sec">Ce que les candidats lisent avant de réserver.</p></div>
            <a class="btn btn-secondary" routerLink="/pro/profil/apercu"><svg nrIcon="eye"></svg>Voir comme un candidat</a>
          }
        </div>
        <div class="cols">
          <div class="mc">
            @if (!programs) {
            <form class="card" aria-labelledby="h-prof" (ngSubmit)="saveProfile()">
              <h2 class="h16" id="h-prof">Votre présentation</h2>
              <div class="grid2">
                <label class="field"><span class="lbl">Votre titre</span><span class="input"><input name="headline" maxlength="120" [(ngModel)]="headline" [placeholder]="p.coach.job + ' · 8 ans en recrutement tech'"></span></label>
                <label class="field"><span class="lbl">Ville</span><span class="input"><input name="city" maxlength="60" [(ngModel)]="city" placeholder="Tunis"></span></label>
              </div>
              <label class="field"><span class="lbl">Votre parcours et votre façon de coacher</span>
                <span class="input area"><textarea name="bio" maxlength="1500" style="min-height: 120px" [(ngModel)]="bio"></textarea></span>
                <span class="hint">{{ bio.length }} / 1 500 caractères. Sans téléphone ni e-mail : tout passe par l’app.</span></label>
              <fieldset class="field"><legend class="lbl" style="margin-bottom: 6px">Langues des séances</legend>
                <div class="row wrap" style="gap: 14px">@for (l of languages; track l) {
                  <label class="check"><input type="checkbox" [checked]="langs().has(l)" (change)="toggleLang(l)">{{ languageLabel[l] }}</label> }</div></fieldset>
              <fieldset class="field"><legend class="lbl" style="margin-bottom: 6px">Spécialités</legend>
                <div class="row wrap" style="gap: 14px">@for (s of specialties; track s) {
                  <label class="check"><input type="checkbox" [checked]="specs().has(s)" (change)="toggleSpec(s)">{{ specialtyLabel[s] }}</label> }</div></fieldset>
              <div class="row" style="justify-content: flex-end"><button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button></div>
            </form>
            } @else {
            <section class="card" aria-labelledby="h-formats">
              <div class="card-h"><h2 class="h16" id="h-formats">Vos programmes</h2><span class="c11m c-sec">{{ p.formats.length }}</span></div>
              @for (f of p.formats; track f.id) {
                <div class="lrow tight">
                  <div class="col" style="gap: 2px; flex: 1; min-width: 0"><span class="row wrap" style="gap: 8px"><b class="t13">{{ f.title }}</b>@if (!f.active) { <span class="badge bd-o">Masqué</span> }</span>
                    <span class="c11 c-sec">{{ facts(f) }} · {{ dt(f.priceMillimes) }}@if (f.reviews) { · ★ {{ rating(f.rating) }} ({{ f.reviews }}) }</span></div>
                  <button class="ib ib-ghost ib-sm" type="button" aria-label="Modifier" (click)="editFormat(f)"><svg nrIcon="edit"></svg></button>
                  <button class="ib ib-ghost ib-sm" type="button" aria-label="Supprimer" (click)="askDelete(f)"><svg nrIcon="trash"></svg></button>
                </div>
              } @empty { <p class="b13 c-sec">Pas encore de programme : votre profil n’apparaît aux candidats que si vous en proposez un.</p> }
              <p class="c11 c-sec">Toujours en individuel. Le paiement passe par l’app ; la commission est de 15 % par séance.</p>
            </section>
            }
          </div>
          <aside class="sc">
            @if (!programs) {
              <section class="card" aria-labelledby="h-offer">
                <div class="card-h"><h2 class="h16" id="h-offer">Vos programmes</h2><a class="c11" routerLink="/pro/programmes">Modifier</a></div>
                @for (f of offered(); track f.id) {
                  <div class="row between b13" style="gap: 12px"><span>{{ f.title }}</span><b style="white-space: nowrap">{{ dt(f.priceMillimes) }}</b></div>
                } @empty { <p class="b13 c-sec">Aucun programme proposé : votre profil n’apparaît pas aux candidats.</p> }
              </section>
            }
            <section class="card" aria-labelledby="h-tips">
              @if (programs) {
                <h2 class="h16" id="h-tips">Des programmes clairs</h2>
                <span class="li"><svg nrIcon="check"></svg>Un titre qui dit ce qu’on y fait : « Simulation d’entretien RH ».</span>
                <span class="li"><svg nrIcon="check"></svg>Deux ou trois programmes suffisent.</span>
              } @else {
                <h2 class="h16" id="h-tips">Un profil qui donne confiance</h2>
                <span class="li"><svg nrIcon="check"></svg>Un titre précis : votre métier et votre secteur.</span>
                <span class="li"><svg nrIcon="check"></svg>Deux ou trois programmes clairs, avec leur durée.</span>
              }
              <span class="li"><svg nrIcon="check"></svg><span>Des créneaux ouverts dans votre <a routerLink="/pro/agenda">agenda</a>.</span></span>
            </section>
          </aside>
        </div>
      }
    </main>
    @if (draft(); as d) {
      <nr-modal [title]="d.id ? 'Modifier le programme' : 'Nouveau programme'" (closed)="draft.set(null)">
        <form class="col" style="gap: 14px" (ngSubmit)="saveFormat(d)">
          <label class="field"><span class="lbl">Titre</span><span class="input"><input name="title" maxlength="80" [(ngModel)]="d.title" placeholder="Simulation d’entretien RH"></span></label>
          <label class="field"><span class="lbl">Description</span><span class="input area"><textarea name="description" maxlength="300" style="min-height: 64px" [(ngModel)]="d.description"></textarea></span></label>
          <div class="grid3">
            <label class="field"><span class="lbl">Durée</span><span class="sel"><select name="minutes" [(ngModel)]="d.minutes">
              @for (m of durations; track m) { <option [ngValue]="m">{{ m }} min</option> }</select><svg nrIcon="chevron-down"></svg></span></label>
            <label class="field"><span class="lbl">Séances</span><span class="sel"><select name="sessions" [(ngModel)]="d.sessions">
              @for (n of [1, 2, 3, 4, 5, 6, 8, 10]; track n) { <option [ngValue]="n">{{ n === 1 ? '1 séance' : n + ' séances' }}</option> }</select><svg nrIcon="chevron-down"></svg></span></label>
            <label class="field"><span class="lbl">Prix total (DT)</span><span class="input"><input type="number" name="price" min="1" max="2000" step="1" [(ngModel)]="d.price"></span></label>
          </div>
          <label class="check"><input type="checkbox" name="active" [(ngModel)]="d.active">Proposé aux candidats</label>
          @if (formatError()) { <p class="callout danger" role="alert">{{ formatError() }}</p> }
          <div class="row" style="justify-content: flex-end"><button class="btn btn-ghost" type="button" (click)="draft.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button></div>
        </form>
      </nr-modal>
    }
    <nr-confirm [(ask)]="ask" />
  `,
})
export class ProProfilePage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  /** « Programmes » in the menu: the list alone (S44). */
  protected readonly programs = inject(ActivatedRoute).snapshot.data['focus'] === 'formats';
  protected readonly profile = signal<MyProfile | null>(null);
  protected readonly offered = computed(() => (this.profile()?.formats ?? []).filter((f) => f.active));
  protected readonly langs = signal(new Set<Language>());
  protected readonly specs = signal(new Set<Specialty>());
  protected readonly draft = signal<FormatDraft | null>(null);
  protected readonly error = signal('');
  protected readonly formatError = signal('');
  protected readonly busy = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly status = STATUS;
  protected readonly languages = LANGUAGES;
  protected readonly languageLabel = LANGUAGE_LABEL;
  protected readonly specialties = SPECIALTIES;
  protected readonly specialtyLabel = SPECIALTY_LABEL;
  protected readonly durations = [30, 45, 60, 75, 90, 120];
  protected readonly facts = formatFacts;
  protected readonly dt = fmtDt;
  protected readonly rating = fmtRating;
  protected headline = '';
  protected city = '';
  protected bio = '';

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const p = await this.api.get<MyProfile>('/api/coach/pro/profile');
      this.profile.set(p);
      this.headline = p.coach.headline ?? '';
      this.city = p.coach.city ?? '';
      this.bio = p.coach.bio ?? '';
      this.langs.set(new Set(p.coach.languages));
      this.specs.set(new Set(p.coach.specialties));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected toggleLang(l: Language): void {
    const next = new Set(this.langs());
    if (!next.delete(l)) next.add(l);
    this.langs.set(next);
  }

  protected toggleSpec(s: Specialty): void {
    const next = new Set(this.specs());
    if (!next.delete(s)) next.add(s);
    this.specs.set(next);
  }

  protected async saveProfile(): Promise<void> {
    this.busy.set(true);
    try {
      this.profile.set(await this.api.put<MyProfile>('/api/coach/pro/profile', {
        headline: this.headline.trim() || null, city: this.city.trim() || null, bio: this.bio.trim() || null,
        languages: [...this.langs()], specialties: [...this.specs()],
      }));
      this.toast.ok('Profil enregistré.');
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected editFormat(f: FormatView | null): void {
    this.formatError.set('');
    this.draft.set(f
      ? { id: f.id, title: f.title, description: f.description ?? '', minutes: f.minutes, sessions: f.sessions, price: f.priceMillimes / 1000, active: f.active }
      : { id: null, title: '', description: '', minutes: 60, sessions: 1, price: 60, active: true });
  }

  protected async saveFormat(d: FormatDraft): Promise<void> {
    this.busy.set(true);
    this.formatError.set('');
    const body = {
      title: d.title.trim(), description: d.description.trim() || null, minutes: d.minutes, sessions: d.sessions,
      priceMillimes: Math.round(Number(d.price) * 1000), active: d.active,
    };
    try {
      if (d.id) await this.api.put(`/api/coach/pro/formats/${d.id}`, body);
      else await this.api.post('/api/coach/pro/formats', body);
      this.draft.set(null);
      this.toast.ok('Programme enregistré.');
      await this.load();
    } catch (e) {
      const fields = Object.values((e as ApiError).fields ?? {});
      this.formatError.set(fields.length ? fields.join(' ') : messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected askDelete(f: FormatView): void {
    this.ask.set({
      title: 'Supprimer ce programme ?',
      text: `« ${f.title} » n’est plus proposé. Les séances déjà réservées restent.`,
      confirm: 'Supprimer',
      danger: true,
      run: async () => {
        await this.api.delete(`/api/coach/pro/formats/${f.id}`);
        await this.load();
      },
    });
  }
}
