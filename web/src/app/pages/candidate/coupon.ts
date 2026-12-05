import { Component, inject, model, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';

export interface Coupon { code: string; percent: number }

/** « Code promo » before paying: checked by the server, which also applies it to the order. */
@Component({
  selector: 'nr-coupon',
  imports: [FormsModule],
  template: `
    @if (applied(); as c) {
      <p class="row wrap b13" style="gap: 8px" role="status"><span class="badge bd-s"><span class="dot"></span>Code {{ c.code }} : −{{ c.percent }} %</span>
        <button class="btn btn-ghost btn-sm" type="button" (click)="applied.set(null)">Retirer</button></p>
    } @else {
      <form class="row wrap" style="gap: 8px; align-items: center" (submit)="$event.preventDefault(); check()">
        <span class="input" style="max-width: 220px"><input [(ngModel)]="code" name="coupon" maxlength="32" autocomplete="off"
          aria-label="Code promo" placeholder="Code promo"></span>
        <button class="btn btn-secondary btn-sm" type="submit" [disabled]="busy() || !code.trim()">{{ busy() ? 'Vérification…' : 'Appliquer' }}</button>
        @if (error()) { <span class="hint err" role="alert">{{ error() }}</span> }
      </form>
    }
  `,
})
export class CouponField {
  private readonly api = inject(Api);

  readonly applied = model<Coupon | null>(null);
  protected code = '';
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected async check(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      this.applied.set(await this.api.get<Coupon>(`/api/account/payments/coupons/${encodeURIComponent(this.code.trim())}`));
      this.code = '';
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}

/** The price after a code, as the server counts it: 1 DT at least, unless free. */
export function afterCoupon(millimes: number, c: Coupon | null): number {
  if (!c) return millimes;
  const left = millimes - Math.round((millimes * c.percent) / 100);
  return left > 0 && left < 1000 ? Math.min(millimes, 1000) : left;
}
