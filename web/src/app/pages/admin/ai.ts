import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDateTime, fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';

interface Provider { id: string; name: string; baseUrl: string; keyHint: string | null; keyChangedAt: string | null; enabled: boolean }
interface Model { id: string; providerId: string; provider: string; model: string; inputPer1m: number; outputPer1m: number; enabled: boolean }
interface Chain { task: string; label: string; hint: string; modelIds: string[]; own: boolean }
interface TaskCost { task: string; label: string; usd: number; calls: number }
interface Overview {
  providers: Provider[]; models: Model[]; chains: Chain[];
  settings: { dailyCallsPerUser: number; monthlyBudgetUsd: number | null };
  monthSpentUsd: number; byTask: TaskCost[]; calls24h: number; errors24h: number;
}
interface Usage { days: { day: string; calls: number; errors: number; usd: number }[]; errors: { at: string; task: string; model: string; error: string; ms: number }[] }
interface Probe { ok: boolean; error: string | null; ms: number }

const usd = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const month = new Intl.DateTimeFormat('fr-FR', { month: 'long', year: 'numeric' });

/** S18: the AI providers and their keys, the models, the chain of each task and the budget. Admin only. */
@Component({
  selector: 'nr-admin-ai',
  imports: [FormsModule, Icon, Modal, Confirm],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">IA : clés, modèles et budget</h1>
          <p class="b13 c-sec">Chaque tâche suit une chaîne de modèles : si le premier ne répond pas, le suivant prend le relais.</p>
        </div>
        <button class="btn btn-primary" type="button" (click)="editProvider(null)"><svg nrIcon="plus"></svg>Nouvelle clé</button>
      </div>

      @if (loadError()) {
        <div class="callout danger" role="alert">{{ loadError() }} <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (!data()) {
        <div class="loading sk" aria-live="polite"><span class="spin"></span>Chargement…</div>
      } @else {
        @let d = data()!;
        @if (!d.providers.length) {
          <div class="callout brand"><svg nrIcon="info"></svg><span>Aucune clé pour l’instant : l’IA ne répond pas. Ajoutez la clé gratuite de NVIDIA (build.nvidia.com), puis ses modèles.</span></div>
        }
        <div class="cols">
          <div class="mc">
            <section class="card" aria-label="Fournisseurs et clés">
              <div class="card-h"><h2 class="h16">Fournisseurs et clés</h2><span class="c11 c-sec">Jamais affichées en entier</span></div>
              @if (d.providers.length) {
                <div class="tbl-box">
                  <table class="tbl">
                    <thead><tr><th scope="col">Nom</th><th scope="col">Adresse de l’API</th><th scope="col">Clé</th><th scope="col">Clé changée le</th><th scope="col">État</th><th scope="col"><span class="sr-only">Actions</span></th></tr></thead>
                    <tbody>
                      @for (p of d.providers; track p.id) {
                        <tr>
                          <td class="t13">{{ p.name }}</td>
                          <td class="mono c-sec">{{ host(p.baseUrl) }}</td>
                          <td class="mono">{{ p.keyHint ?? '—' }}</td>
                          <td>{{ p.keyChangedAt ? day(p.keyChangedAt) : '—' }}</td>
                          <td>
                            @if (p.enabled) { <span class="badge bd-s"><span class="dot"></span>Actif</span> }
                            @else { <span class="badge bd-n"><span class="dot"></span>Désactivé</span> }
                          </td>
                          <td><button class="btn btn-ghost btn-sm" type="button" (click)="editProvider(p)">Modifier</button></td>
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
              } @else {
                <p class="b13 c-sec">Aucun fournisseur.</p>
              }
            </section>

            <section class="card" aria-label="Chaînes par tâche">
              <div class="card-h"><h2 class="h16">Chaînes par tâche</h2><span class="c11 c-sec">De gauche à droite : le premier modèle, puis les relais</span></div>
              <div>
                @for (c of d.chains; track c.task) {
                  <div class="lrow tight" style="align-items: flex-start">
                    <span class="grow col" style="gap: 8px; min-width: 0">
                    <span class="col" style="gap: 2px"><b class="t13">{{ c.label }}</b><span class="c11 c-sec">{{ c.hint }}</span></span>
                    <span class="row wrap" style="gap: 6px">
                      @if (c.task !== '*' && !c.own) {
                        <span class="c11 c-sec">Comme la chaîne par défaut</span>
                      } @else if (!c.modelIds.length) {
                        <span class="badge bd-w">Aucun modèle</span>
                      } @else {
                        @for (id of c.modelIds; track id; let last = $last) {
                          <span class="chip static" [class.c-sec]="!modelById(id)?.enabled">{{ short(id) }}</span>
                          @if (!last) { <svg nrIcon="arrow" class="ic-14 c-sec"></svg> }
                        }
                      }
                    </span>
                    </span>
                    <button class="btn btn-ghost btn-sm" type="button" (click)="editChain(c)" [attr.aria-label]="'Modifier la chaîne : ' + c.label">Modifier</button>
                  </div>
                }
              </div>
            </section>
          </div>

          <aside class="sc">
            <section class="card" aria-label="Budget du mois">
              <div class="card-h"><h2 class="h16">Budget du mois</h2><span class="c11 c-sec">{{ monthLabel }}</span></div>
              <div class="row">
                <b class="d28">{{ money(d.monthSpentUsd) }}&nbsp;$</b>
                <span class="b13 c-sec">{{ d.settings.monthlyBudgetUsd != null ? 'sur ' + money(d.settings.monthlyBudgetUsd) + ' $' : 'sans limite' }}</span>
              </div>
              @if (d.settings.monthlyBudgetUsd) {
                <div class="prog" role="img" [attr.aria-label]="budgetShare() + ' % du budget'"><span [style.width.%]="budgetShare()"></span></div>
              }
              <div>
                @for (t of d.byTask; track t.task) {
                  <div class="row between"><span class="b12">{{ t.label }}</span><b class="l12">{{ money(t.usd) }}&nbsp;$</b></div>
                } @empty {
                  <p class="c11 c-sec">Aucun appel payant ce mois-ci.</p>
                }
              </div>
              <div class="row between">
                <span class="c11 c-sec">{{ d.settings.dailyCallsPerUser }} appels par personne et par jour · {{ d.calls24h }} appels en 24 h{{ d.errors24h ? ', ' + d.errors24h + ' en erreur' : '' }}</span>
                <button class="btn btn-ghost btn-sm" type="button" (click)="editSettings()">Modifier</button>
              </div>
            </section>

            <section class="card" aria-label="Modèles">
              <div class="card-h"><h2 class="h16">Modèles</h2>
                <button class="btn btn-ghost btn-sm" type="button" [disabled]="!d.providers.length" (click)="newModel()"><svg nrIcon="plus"></svg>Ajouter un modèle</button></div>
              <div>
                @for (m of d.models; track m.id) {
                  <div class="lrow tight" style="flex-direction: column; align-items: stretch; gap: 6px">
                    <span class="col" style="gap: 2px; min-width: 0"><b class="mono" style="overflow-wrap: anywhere" [class.c-sec]="!m.enabled">{{ m.model }}</b>
                      <span class="c11 c-sec">{{ m.provider }} · {{ price(m) }}</span></span>
                    <span class="row between">
                      <label class="check"><input class="switch" type="checkbox" [checked]="m.enabled" (change)="toggleModel(m)" [attr.aria-label]="(m.enabled ? 'Désactiver ' : 'Activer ') + m.model">{{ m.enabled ? 'Actif' : 'Désactivé' }}</label>
                      <span class="row" style="gap: 4px">
                        <button class="btn btn-ghost btn-sm" type="button" [disabled]="testing() === m.id" (click)="test(m)">{{ testing() === m.id ? 'Test…' : 'Tester' }}</button>
                        <button class="ib ib-ghost ib-sm" type="button" (click)="deleteModel(m)" [attr.aria-label]="'Supprimer ' + m.model"><svg nrIcon="trash"></svg></button>
                      </span>
                    </span>
                  </div>
                } @empty {
                  <p class="b13 c-sec">Aucun modèle.</p>
                }
              </div>
              <p class="c11 c-sec">Prix en dollars US par million de jetons.</p>
            </section>

            <section class="card" aria-label="Erreurs récentes">
              <div class="card-h"><h2 class="h16">Erreurs récentes</h2>
                <button class="btn btn-ghost btn-sm" type="button" (click)="loadUsage()"><svg nrIcon="refresh"></svg>{{ usage() ? 'Actualiser' : 'Afficher' }}</button></div>
              @if (usage(); as u) {
                @for (e of u.errors; track $index) {
                  <div class="row between"><span class="b12">{{ e.model }} · <span class="mono">{{ e.error }}</span></span><span class="c11 c-sec">{{ dateTime(e.at) }}</span></div>
                } @empty {
                  <p class="c11 c-sec">Aucune erreur ces 7 derniers jours.</p>
                }
              } @else {
                <p class="c11 c-sec">Le nom du modèle et le code de l’erreur, jamais le texte envoyé.</p>
              }
            </section>
          </aside>
        </div>
      }
    </main>

    @if (provider(); as p) {
      <nr-modal [title]="p.id ? 'Modifier ' + p.name : 'Nouvelle clé'" (closed)="provider.set(null)">
        <form class="col" (ngSubmit)="saveProvider(p)">
          <label class="field"><span class="lbl">Nom</span>
            <span class="input"><input name="name" [(ngModel)]="p.name" required maxlength="60" placeholder="Par exemple : NVIDIA"></span></label>
          <label class="field"><span class="lbl">Adresse de l’API</span>
            <span class="input"><input name="baseUrl" [(ngModel)]="p.baseUrl" required maxlength="200" placeholder="https://integrate.api.nvidia.com/v1"></span>
            <span class="hint">Une API compatible OpenAI (chat/completions), en https.</span></label>
          <label class="field"><span class="lbl">Clé</span>
            <span class="input"><input name="apiKey" type="password" [(ngModel)]="p.apiKey" [required]="!p.id" maxlength="400" autocomplete="off"></span>
            <span class="hint">{{ p.id ? 'Laissez vide pour garder la clé actuelle.' : 'Chiffrée avant d’être enregistrée ; seuls ses derniers caractères restent visibles.' }}</span></label>
          @if (p.id) {
            <label class="check"><input class="switch" type="checkbox" name="enabled" [(ngModel)]="p.enabled"> Actif</label>
          }
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row between">
            @if (p.id) {
              <button class="btn btn-danger" type="button" (click)="deleteProvider(p)">Supprimer</button>
            } @else { <span></span> }
            <span class="row">
              <button class="btn btn-ghost" type="button" (click)="provider.set(null)">Annuler</button>
              <button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button>
            </span>
          </div>
        </form>
      </nr-modal>
    }

    @if (modelForm(); as m) {
      <nr-modal title="Ajouter un modèle" (closed)="modelForm.set(null)">
        <form class="col" (ngSubmit)="saveModel(m)">
          <label class="field"><span class="lbl">Fournisseur</span>
            <span class="sel"><select name="providerId" [(ngModel)]="m.providerId" required>
              @for (p of data()?.providers ?? []; track p.id) { <option [value]="p.id">{{ p.name }}</option> }
            </select><svg nrIcon="chevron-down"></svg></span></label>
          <label class="field"><span class="lbl">Identifiant du modèle</span>
            <span class="input"><input class="mono" name="model" [(ngModel)]="m.model" required maxlength="120" placeholder="meta/llama-3.3-70b-instruct"></span></label>
          <div class="row">
            <label class="field grow"><span class="lbl">Entrée ($ par million de jetons)</span>
              <span class="input"><input name="in" type="number" min="0" step="0.01" [(ngModel)]="m.inputPer1m" required></span></label>
            <label class="field grow"><span class="lbl">Sortie ($ par million de jetons)</span>
              <span class="input"><input name="out" type="number" min="0" step="0.01" [(ngModel)]="m.outputPer1m" required></span></label>
          </div>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="modelForm.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Ajouter</button>
          </div>
        </form>
      </nr-modal>
    }

    @if (chain(); as c) {
      <nr-modal [title]="'Chaîne : ' + c.label" (closed)="chain.set(null)">
        <p class="b13 c-sec">Le premier modèle répond ; s’il échoue, le suivant prend le relais.</p>
        <div>
          @for (id of c.modelIds; track id; let i = $index, first = $first, last = $last) {
            <div class="lrow tight">
              <span class="badge bd-n">{{ i + 1 }}</span>
              <span class="grow mono">{{ modelById(id)?.model ?? id }}</span>
              <button class="ib ib-ghost ib-sm" type="button" [disabled]="first" (click)="move(c, i, -1)" aria-label="Monter"><svg nrIcon="chevron-up"></svg></button>
              <button class="ib ib-ghost ib-sm" type="button" [disabled]="last" (click)="move(c, i, 1)" aria-label="Descendre"><svg nrIcon="chevron-down"></svg></button>
              <button class="ib ib-ghost ib-sm" type="button" (click)="removeFromChain(c, i)" aria-label="Retirer"><svg nrIcon="x"></svg></button>
            </div>
          } @empty {
            <p class="b13 c-sec">{{ c.task === '*' ? 'Aucun modèle : les tâches sans chaîne à elles ne répondront pas.' : 'Aucun modèle : la tâche suivra la chaîne par défaut.' }}</p>
          }
        </div>
        @if (addable(c).length && c.modelIds.length < 8) {
          <label class="field"><span class="lbl">Ajouter un modèle</span>
            <span class="sel"><select #pick (change)="addToChain(c, pick.value); pick.value = ''">
              <option value="">Choisir…</option>
              @for (m of addable(c); track m.id) { <option [value]="m.id">{{ m.model }} ({{ m.provider }})</option> }
            </select><svg nrIcon="chevron-down"></svg></span></label>
        }
        @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-ghost" type="button" (click)="chain.set(null)">Annuler</button>
          <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="saveChain(c)">Enregistrer</button>
        </div>
      </nr-modal>
    }

    @if (settings(); as s) {
      <nr-modal title="Limites et budget" (closed)="settings.set(null)">
        <form class="col" (ngSubmit)="saveSettings(s)">
          <label class="field"><span class="lbl">Appels par personne et par jour</span>
            <span class="input"><input name="daily" type="number" min="1" max="10000" [(ngModel)]="s.dailyCallsPerUser" required></span></label>
          <label class="field"><span class="lbl">Budget du mois (dollars US)</span>
            <span class="input"><input name="budget" type="number" min="0" step="1" [(ngModel)]="s.monthlyBudgetUsd"></span>
            <span class="hint">Une fois atteint, seuls les modèles gratuits répondent. Vide : sans limite.</span></label>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="settings.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy()">Enregistrer</button>
          </div>
        </form>
      </nr-modal>
    }

    <nr-confirm [(ask)]="ask" />
  `,
})
export class AdminAi {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  protected readonly data = signal<Overview | null>(null);
  protected readonly loadError = signal('');
  protected readonly usage = signal<Usage | null>(null);
  protected readonly testing = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly formError = signal('');
  protected readonly provider = signal<{ id: string | null; name: string; baseUrl: string; apiKey: string; enabled: boolean } | null>(null);
  protected readonly modelForm = signal<{ providerId: string; model: string; inputPer1m: number; outputPer1m: number } | null>(null);
  protected readonly chain = signal<Chain | null>(null);
  protected readonly settings = signal<{ dailyCallsPerUser: number; monthlyBudgetUsd: number | null } | null>(null);
  protected readonly ask = signal<Ask | null>(null);

  protected readonly monthLabel = month.format(new Date()).replace(/^./, (c) => c.toUpperCase());
  protected readonly budgetShare = computed(() => {
    const d = this.data();
    const budget = d?.settings.monthlyBudgetUsd;
    return d && budget ? Math.min(100, Math.round((d.monthSpentUsd / budget) * 100)) : 0;
  });
  protected readonly day = fmtDay;
  protected readonly dateTime = fmtDateTime;

  constructor() {
    void this.load();
  }

  async load(): Promise<void> {
    this.loadError.set('');
    try {
      this.data.set(await this.api.get<Overview>('/api/ai/admin/overview'));
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  protected async loadUsage(): Promise<void> {
    try {
      this.usage.set(await this.api.get<Usage>('/api/ai/admin/usage'));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected money(v: number | null | undefined): string {
    return usd.format(Number(v ?? 0));
  }

  /** What a model costs: « gratuit », or the two prices. */
  protected price(m: Model): string {
    return m.inputPer1m || m.outputPer1m ? `entrée ${this.money(m.inputPer1m)} $ · sortie ${this.money(m.outputPer1m)} $` : 'gratuit';
  }

  protected host(url: string): string {
    return url.replace(/^https?:\/\//, '');
  }

  protected modelById(id: string): Model | undefined {
    return this.data()?.models.find((m) => m.id === id);
  }

  /** « meta/llama-3.3-70b-instruct » reads « llama-3.3-70b ». */
  protected short(id: string): string {
    const name = this.modelById(id)?.model ?? '?';
    return name.split('/').pop()!.replace(/-instruct$/, '');
  }

  protected addable(c: Chain): Model[] {
    return (this.data()?.models ?? []).filter((m) => m.enabled && !c.modelIds.includes(m.id));
  }

  protected editProvider(p: Provider | null): void {
    this.formError.set('');
    this.provider.set(p ? { id: p.id, name: p.name, baseUrl: p.baseUrl, apiKey: '', enabled: p.enabled }
      : { id: null, name: '', baseUrl: 'https://integrate.api.nvidia.com/v1', apiKey: '', enabled: true });
  }

  protected async saveProvider(p: { id: string | null; name: string; baseUrl: string; apiKey: string; enabled: boolean }): Promise<void> {
    const body = { name: p.name.trim(), baseUrl: p.baseUrl.trim(), apiKey: p.apiKey.trim() || null, enabled: p.enabled };
    await this.submit(async () => {
      if (p.id) await this.api.patch(`/api/ai/admin/providers/${p.id}`, body);
      else await this.api.post('/api/ai/admin/providers', body);
      this.provider.set(null);
      this.toast.ok(p.id ? 'Fournisseur enregistré.' : 'Clé ajoutée. Ajoutez maintenant ses modèles.');
    });
  }

  protected deleteProvider(p: { id: string | null; name: string }): void {
    this.provider.set(null);
    this.ask.set({
      title: `Supprimer ${p.name} ?`,
      text: 'La clé et les modèles de ce fournisseur sont effacés ; les chaînes ne les utilisent plus.',
      confirm: 'Supprimer', danger: true,
      run: async () => {
        await this.api.delete(`/api/ai/admin/providers/${p.id}`);
        this.toast.ok('Fournisseur supprimé.');
        await this.load();
      },
    });
  }

  protected newModel(): void {
    this.formError.set('');
    this.modelForm.set({ providerId: this.data()?.providers[0]?.id ?? '', model: '', inputPer1m: 0, outputPer1m: 0 });
  }

  protected async saveModel(m: { providerId: string; model: string; inputPer1m: number; outputPer1m: number }): Promise<void> {
    await this.submit(async () => {
      await this.api.post('/api/ai/admin/models', { ...m, model: m.model.trim() });
      this.modelForm.set(null);
      this.toast.ok('Modèle ajouté. Placez-le dans une chaîne pour qu’il serve.');
    });
  }

  protected async toggleModel(m: Model): Promise<void> {
    try {
      await this.api.patch(`/api/ai/admin/models/${m.id}`, { enabled: !m.enabled });
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
      await this.load();
    }
  }

  protected deleteModel(m: Model): void {
    this.ask.set({
      title: `Supprimer ${m.model} ?`,
      text: 'Le modèle sort aussi des chaînes où il était.',
      confirm: 'Supprimer', danger: true,
      run: async () => {
        await this.api.delete(`/api/ai/admin/models/${m.id}`);
        this.toast.ok('Modèle supprimé.');
        await this.load();
      },
    });
  }

  protected async test(m: Model): Promise<void> {
    this.testing.set(m.id);
    try {
      const probe = await this.api.post<Probe>(`/api/ai/admin/models/${m.id}/test`);
      if (probe.ok) this.toast.ok(`${m.model} répond (${probe.ms} ms).`);
      else this.toast.error(`${m.model} ne répond pas : ${probe.error ?? 'erreur inconnue'}.`);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.testing.set(null);
    }
  }

  protected editChain(c: Chain): void {
    this.formError.set('');
    this.chain.set({ ...c, modelIds: c.task !== '*' && !c.own ? [] : [...c.modelIds] });
  }

  protected move(c: Chain, i: number, by: number): void {
    const ids = [...c.modelIds];
    [ids[i], ids[i + by]] = [ids[i + by], ids[i]];
    this.chain.set({ ...c, modelIds: ids });
  }

  protected removeFromChain(c: Chain, i: number): void {
    this.chain.set({ ...c, modelIds: c.modelIds.filter((_, k) => k !== i) });
  }

  protected addToChain(c: Chain, id: string): void {
    if (id) this.chain.set({ ...c, modelIds: [...c.modelIds, id] });
  }

  protected async saveChain(c: Chain): Promise<void> {
    await this.submit(async () => {
      await this.api.put(`/api/ai/admin/chains/${encodeURIComponent(c.task)}`, { modelIds: c.modelIds });
      this.chain.set(null);
      this.toast.ok('Chaîne enregistrée.');
    });
  }

  protected editSettings(): void {
    const s = this.data()?.settings;
    this.formError.set('');
    this.settings.set({ dailyCallsPerUser: s?.dailyCallsPerUser ?? 200, monthlyBudgetUsd: s?.monthlyBudgetUsd ?? null });
  }

  protected async saveSettings(s: { dailyCallsPerUser: number; monthlyBudgetUsd: number | null }): Promise<void> {
    const budget = s.monthlyBudgetUsd === null || (s.monthlyBudgetUsd as unknown) === '' ? null : Number(s.monthlyBudgetUsd);
    await this.submit(async () => {
      await this.api.put('/api/ai/admin/settings', { dailyCallsPerUser: Number(s.dailyCallsPerUser), monthlyBudgetUsd: budget });
      this.settings.set(null);
      this.toast.ok('Limites enregistrées.');
    });
  }

  /** Runs a form's call, shows its error in the form, then reloads the page's data. */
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
