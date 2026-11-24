import { Component, inject, input, output, signal } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { EntryKind, ProfileView, label, KINDS } from './model';

interface ImportEntry { kind: EntryKind; title: string; org: string; place: string; dates: string; text: string; bullets: string[]; tools: string[] }
interface ImportSkill { name: string; group: string; evidence: string }
interface ImportLanguage { name: string; level: string }
interface ImportLink { label: string; url: string }
interface ImportProposal {
  profile?: { target?: string; city?: string };
  entries?: ImportEntry[]; skills?: ImportSkill[]; languages?: ImportLanguage[]; links?: ImportLink[];
}
interface ImportRead { proposal: ImportProposal; chars: number; entries: number; skills: number }

/**
 * S26 and S22 « Importer mon CV »: a PDF or Word file, read by the server, then turned by the AI
 * into a proposal. The candidate keeps what is right; nothing enters the profile before « Ajouter ».
 */
@Component({
  selector: 'nr-cv-import',
  imports: [Icon],
  template: `
    @if (!read()) {
      <label class="drop" [class.is-busy]="busy()" (dragover)="$event.preventDefault()" (drop)="dropped($event)">
        <input type="file" accept=".pdf,.docx,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document"
          [disabled]="busy()" (change)="picked($event)" />
        @if (busy()) {
          <span class="spin"></span><b class="t14">L’IA lit votre CV…</b><span class="c11 c-sec">Environ 20 secondes.</span>
        } @else {
          <svg nrIcon="upload" class="ic-20"></svg><b class="t14">Choisir mon CV</b>
          <span class="c11 c-sec">PDF ou Word (.docx), 5 Mo au plus. Ou déposez-le ici.</span>
        }
      </label>
      @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
      <p class="c11 c-sec" style="margin: 0">Votre nom, votre e-mail, votre téléphone et vos liens sont retirés avant l’IA. Le fichier n’est pas gardé.</p>
    } @else {
      @let r = read()!;
      <div style="display: flex; flex-direction: column; gap: 14px">
        <div class="callout brand"><svg nrIcon="check"></svg><span>Voici ce que l’IA a trouvé. Décochez ce qui est faux, puis ajoutez le reste à votre profil.</span></div>
        @if (r.proposal.profile?.target || r.proposal.profile?.city) {
          <div class="row wrap" style="gap: 8px">
            @if (r.proposal.profile?.target) { <label class="pill"><input type="checkbox" [checked]="keepTarget()" (change)="keepTarget.set(!keepTarget())">Poste visé : {{ r.proposal.profile?.target }}</label> }
            @if (r.proposal.profile?.city) { <label class="pill"><input type="checkbox" [checked]="keepCity()" (change)="keepCity.set(!keepCity())">Ville : {{ r.proposal.profile?.city }}</label> }
          </div>
        }
        @if (r.proposal.entries?.length) {
          <h3 class="t14" style="margin: 0">Parcours ({{ r.proposal.entries!.length }})</h3>
          @for (e of r.proposal.entries!; track $index) {
            <label class="imp">
              <input type="checkbox" [checked]="!offEntries().has($index)" (change)="flip(offEntries, $index)" />
              <span><b class="t13">{{ e.title }}</b>@if (e.org) { · {{ e.org }} }
                <br><span class="c11 c-sec">{{ kindLabel(e.kind) }}@if (e.dates) { · {{ e.dates }} }@if (e.place) { · {{ e.place }} }</span>
                @for (b of e.bullets; track $index) { @if (b) { <br><span class="p12">• {{ b }}</span> } }
              </span>
            </label>
          }
        }
        @if (r.proposal.skills?.length) {
          <h3 class="t14" style="margin: 0">Compétences ({{ r.proposal.skills!.length }})</h3>
          <div class="row wrap" style="gap: 6px">
            @for (s of r.proposal.skills!; track $index) {
              <label class="pill" [title]="s.evidence"><input type="checkbox" [checked]="!offSkills().has($index)" (change)="flip(offSkills, $index)">{{ s.name }}</label>
            }
          </div>
        }
        @if (r.proposal.languages?.length) {
          <h3 class="t14" style="margin: 0">Langues</h3>
          <div class="row wrap" style="gap: 6px">
            @for (l of r.proposal.languages!; track $index) {
              <label class="pill"><input type="checkbox" [checked]="!offLanguages().has($index)" (change)="flip(offLanguages, $index)">{{ l.name }}</label>
            }
          </div>
        }
        @if (r.proposal.links?.length) {
          <h3 class="t14" style="margin: 0">Liens</h3>
          <div class="row wrap" style="gap: 6px">
            @for (l of r.proposal.links!; track $index) {
              <label class="pill"><input type="checkbox" [checked]="!offLinks().has($index)" (change)="flip(offLinks, $index)">{{ l.label }} · {{ l.url }}</label>
            }
          </div>
        }
        @if (!r.entries && !r.skills) {
          <div class="callout">L’IA n’a presque rien trouvé dans ce fichier. Essayez la version Word, ou l’entretien de départ.</div>
        }
        @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
        <div class="row wrap" style="gap: 8px; justify-content: flex-end">
          <button class="btn btn-ghost" type="button" [disabled]="busy()" (click)="reset()">Annuler</button>
          <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="accept()"><svg nrIcon="check"></svg>Ajouter à mon profil</button>
        </div>
      </div>
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 12px; }
    .drop { position: relative; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px; text-align: center;
      min-height: 140px; padding: 20px; border: 1.5px dashed #b9c6bf; border-radius: 12px; background: #f7faf8; cursor: pointer; }
    .drop:hover, .drop:focus-within { border-color: #1d6b4f; background: #eef6f1; }
    .drop.is-busy { cursor: progress; }
    .drop input { position: absolute; inset: 0; opacity: 0; cursor: inherit; }
    .imp { display: flex; gap: 10px; align-items: flex-start; padding: 10px 12px; border: 1px solid #e2e8e3; border-radius: 10px; }
    .imp input { margin-top: 3px; }
    .pill input { margin: 0 6px 0 0; }
  `,
})
export class CvImport {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  readonly cancelled = output<void>();
  readonly imported = output<ProfileView>();
  readonly quiet = input(false);

  protected readonly read = signal<ImportRead | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly keepTarget = signal(true);
  protected readonly keepCity = signal(true);
  protected readonly offEntries = signal(new Set<number>());
  protected readonly offSkills = signal(new Set<number>());
  protected readonly offLanguages = signal(new Set<number>());
  protected readonly offLinks = signal(new Set<number>());

  protected kindLabel(k: EntryKind): string {
    return label(KINDS, k);
  }

  protected picked(e: Event): void {
    const el = e.target as HTMLInputElement;
    const file = el.files?.[0];
    el.value = '';
    if (file) void this.upload(file);
  }

  protected dropped(e: DragEvent): void {
    e.preventDefault();
    const file = e.dataTransfer?.files?.[0];
    if (file && !this.busy()) void this.upload(file);
  }

  private async upload(file: File): Promise<void> {
    this.error.set('');
    if (file.size > 5 * 1024 * 1024) {
      this.error.set('Le fichier dépasse 5 Mo.');
      return;
    }
    const form = new FormData();
    form.append('file', file, file.name);
    this.busy.set(true);
    try {
      this.read.set(await this.api.post<ImportRead>('/api/career/profile/import', form));
      for (const s of [this.offEntries, this.offSkills, this.offLanguages, this.offLinks]) s.set(new Set());
      this.keepTarget.set(true);
      this.keepCity.set(true);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected flip(set: ReturnType<typeof signal<Set<number>>>, i: number): void {
    const next = new Set(set());
    if (next.has(i)) next.delete(i); else next.add(i);
    set.set(next);
  }

  protected reset(): void {
    this.read.set(null);
    this.error.set('');
    this.cancelled.emit();
  }

  protected async accept(): Promise<void> {
    const p = this.read()?.proposal;
    if (!p) return;
    const keep = <T>(list: T[] | undefined, off: Set<number>) => (list ?? []).filter((_, i) => !off.has(i));
    const profile: Record<string, string> = {};
    if (this.keepTarget() && p.profile?.target) profile['target'] = p.profile.target;
    if (this.keepCity() && p.profile?.city) profile['city'] = p.profile.city;
    const chosen = {
      profile,
      entries: keep(p.entries, this.offEntries()),
      skills: keep(p.skills, this.offSkills()),
      languages: keep(p.languages, this.offLanguages()),
      links: keep(p.links, this.offLinks()),
    };
    this.busy.set(true);
    this.error.set('');
    try {
      const view = await this.api.post<ProfileView>('/api/career/profile/import/accept', chosen);
      if (!this.quiet()) this.toast.ok('Ajouté à votre profil.');
      this.read.set(null);
      this.imported.emit(view);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
