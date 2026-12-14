import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { companySlug } from './model';
import { OwnAddress } from './own-address';

interface Address { email: string; kind: 'recruitment' | 'general'; source: 'offer' | 'site' | 'web'; sourceUrl: string | null; status: 'published' | 'to_check' | 'refused'; foundAt: string }

interface ContactView {
  company: string | null; named: boolean; site: string | null; siteSource: string | null;
  status: 'found' | 'no_address' | 'no_site' | 'unreachable' | null; checkedAt: string | null; contacts: Address[]; best: string | null;
}

/** Why nothing was found, in the person's words. */
const NOTHING: Record<string, string> = {
  no_address: 'Le site de l’entreprise ne publie pas d’adresse de recrutement.',
  no_site: 'Nous n’avons pas trouvé le site officiel de cette entreprise.',
  unreachable: 'Le site de l’entreprise ne répondait pas. Réessayez plus tard.',
};

/** The recruitment address of one offer: what the offer or the company's official site publishes, and where it was read. */
@Component({
  selector: 'nr-offer-contact',
  imports: [RouterLink, Icon, Modal, OwnAddress],
  styles: `
    .a { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; padding: 11px 0; border-top: 1px solid var(--border-default); font: 400 13px/18px var(--font); }
    .a:first-child { border-top: 0; padding-top: 0; }
    .a > div { flex: 1 1 240px; min-width: 0; overflow-wrap: anywhere; }
  `,
  template: `
    <nr-modal title="Contact de recrutement" [width]="520" (closed)="closed.emit()">
      @if (view(); as v) {
        <p class="b13" style="margin: 0">@if (v.named && v.company && slug(v.company); as s) { <a [routerLink]="['/app/entreprises', s]" (click)="closed.emit()"><b>{{ v.company }}</b></a> } @else { <b>{{ v.company || 'Entreprise non précisée' }}</b> }@if (v.site) { · <a [href]="v.site" target="_blank" rel="noopener noreferrer">site officiel</a> }</p>
        @if (v.contacts.length) {
          <div>
            @for (c of v.contacts; track c.email) {
              <div class="a"><div><b>{{ c.email }}</b><br><span class="c11 c-sec">{{ c.kind === 'recruitment' ? 'Recrutement' : 'Contact général' }} ·
                  @if (c.source === 'offer') { donnée par l’offre } @else { lue sur <a [href]="c.sourceUrl" target="_blank" rel="noopener noreferrer">{{ c.source === 'web' ? 'une page publique' : 'le site de l’entreprise' }}</a> } · {{ fmtDay(c.foundAt) }}</span></div>
                <span class="badge" [class.bd-s]="c.status === 'published'" [class.bd-w]="c.status !== 'published'">{{ c.status === 'published' ? 'Publiée' : c.status === 'to_check' ? 'À vérifier' : 'E-mail revenu' }}</span></div>
            }
          </div>
        } @else if (!v.named) {
          <p class="callout" style="margin: 0"><svg nrIcon="info"></svg><span>Cette offre ne dit pas le nom de l’entreprise. Postulez depuis l’annonce.</span></p>
        } @else if (v.status) {
          <p class="callout" style="margin: 0"><svg nrIcon="info"></svg><span>{{ NOTHING[v.status] ?? 'Aucune adresse trouvée.' }} Postulez depuis l’annonce.</span></p>
        } @else {
          <p class="b13 c-sec" style="margin: 0">L’offre ne donne pas d’adresse. Nous pouvons lire le site officiel de l’entreprise.</p>
        }
        @if (v.named && v.company && v.status && !v.best) { <nr-own-address [company]="v.company" [working]="busy() === 'own'" [blocked]="!!busy()" (use)="prepare($event)" /> }
        <p class="hint" style="margin: 0">Nous montrons seulement des adresses publiées. Nous n’en devinons aucune.</p>
        <div class="row wrap" style="gap: 8px; justify-content: flex-end">
          @if (canSearch()) {
            <button class="btn btn-sm" [class.btn-primary]="!v.best" [class.btn-ghost]="!!v.best" type="button" [disabled]="!!busy()" (click)="search()">
              @if (busy() === 'search') { <span class="spin"></span>Nous lisons le site… } @else { <svg nrIcon="search"></svg>{{ v.status ? 'Chercher encore' : 'Chercher le contact' }} }</button>
          }
          @if (v.best) {
            <button class="btn btn-primary btn-sm" type="button" [disabled]="!!busy()" (click)="prepare()">
              @if (busy() === 'prepare') { <span class="spin"></span>Préparation… } @else { <svg nrIcon="mail"></svg>Préparer l’e-mail de candidature }</button>
          }
        </div>
      } @else if (error()) {
        <p class="callout danger" style="margin: 0" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      }
    </nr-modal>
  `,
})
export class OfferContact {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  readonly jobId = input.required<string>();
  readonly closed = output<void>();

  protected readonly slug = companySlug;
  protected readonly NOTHING = NOTHING;
  protected readonly fmtDay = fmtDay;
  protected readonly view = signal<ContactView | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal<string | null>(null);
  /** The site is read when the offer itself gives no address to write to. */
  protected readonly canSearch = computed(() => {
    const v = this.view();
    return !!v?.named && !v.contacts.some((c) => c.source === 'offer' && c.status === 'published');
  });

  ngOnInit(): void {
    this.api.get<ContactView>(`/api/career/search/${this.jobId()}/contact`).then((v) => this.view.set(v), (e) => this.error.set(messageOf(e)));
  }

  protected search(): Promise<void> {
    return this.act('search', async () => this.view.set(await this.api.post<ContactView>(`/api/career/search/${this.jobId()}/contact`)));
  }

  /** The CV, the letter and the mail are written, then wait in « Candidatures automatiques » for the person's yes. */
  protected prepare(email?: string): Promise<void> {
    return this.act(email ? 'own' : 'prepare', async () => {
      await this.api.post(`/api/career/auto-apply/offers/${this.jobId()}`, email ? { email } : {});
      this.toast.ok('La candidature est prête : relisez-la.');
      this.closed.emit();
      void this.router.navigate(['/app/candidatures/auto']);
    });
  }

  private async act(name: string, work: () => Promise<unknown>): Promise<void> {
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
