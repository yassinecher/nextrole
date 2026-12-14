import { Component, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api';

interface Info { email: string | null; contactEmail: string | null }

/** How to write to the team: the address set on the server (help, or contact for everything else) and the form. */
@Component({
  selector: 'nr-contact',
  imports: [RouterLink],
  template: `
    @if (address(); as a) { <a class="b13" [href]="'mailto:' + a" dir="ltr"><b>{{ a }}</b></a><span class="b13 c-sec"> · </span> }
    <a class="b13" routerLink="/aide" [queryParams]="{ sujet: topic() }">{{ address() ? 'ou le formulaire' : 'Écrire à l’équipe' }}</a>
  `,
})
export class Contact {
  readonly topic = input('other');
  /** « aide »: help and bugs; « contact »: coaches, partnerships, everything else. */
  readonly box = input<'aide' | 'contact'>('contact');
  private readonly info = signal<Info | null>(null);

  constructor() {
    inject(Api).get<Info>('/api/account/support/info').then((i) => this.info.set(i), () => undefined);
  }

  protected address(): string | null {
    return (this.box() === 'aide' ? this.info()?.email : this.info()?.contactEmail) ?? null;
  }
}
