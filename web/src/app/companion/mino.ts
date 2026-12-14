import { ChangeDetectionStrategy, Component, ElementRef, Injector, OnDestroy, ViewEncapsulation, afterNextRender, effect, inject, input, signal, untracked } from '@angular/core';
import type { CompanionMode } from '../core/companion';
import { Toaster } from '../core/toast';
import { Look, PathKey, Rig, clamp, corner } from './rig';
import { BEHAVIORS, Beh, CORNER, DODO, GROW, ITEMX, MOODS, Mood, OUT, PAGE_CTX, RETOUR, SCENE, SECTION_CTX, START, Step, TOAST, USEX, ZONES } from './scenes';

/**
 * Mino, the little line character of nextrole (approved canvas, version 2), on every page of the platform.
 * He decides alone: a small engine scores his wishes by mood, by the part of the page and by what he just did, then
 * draws one. No AI, no server, no library: SVG paths rebuilt 20 times a second at most, nothing while the tab is hidden.
 *
 * Where: bottom right. 148 px of free margin and more: standing with his corner; 116 px: his rock only; less (phones,
 * tablets, most signed-in pages): smaller, with all his wishes and his corner. He never takes a click: the drawing lets
 * everything through, and a click on him only counts where nothing else would take it. When the pointer or the keyboard
 * is on a button or a field under him, he turns almost transparent; a bar stuck to the bottom is his floor. Behind
 * notifications and dialogs, in front of the voice calls, never on paper. « Masquer » shows only when the pointer is on
 * him (a tap on a phone, or the keyboard); it leaves a 36 px round button, and the choice is kept.
 */

type Size = 'full' | 'rock' | 'small';
type Kind = 'poke' | 'hello' | 'still' | 'fast' | 'scroll';

const NS = 'http://www.w3.org/2000/svg';
/** localStorage: « off » once the visitor has hidden him. */
const KEY = 'nr-mino';
/** The drawing's box at the bottom right of the window, and his ground (px from the bottom). */
const BOX_W = 460;
const BOX_H = 380;
const GROUND = 6;
/** What a click on him leaves alone: it belongs to the page under him. */
const TAKEN = 'a, button, input, select, textarea, label, summary, [role="button"], [contenteditable=""], [contenteditable="true"]';
/**
 * What he stands on at the bottom of the window: the bars that stick there (unsaved changes, the CV review), and in a voice
 * call the last button of the row, which comes under him on a phone.
 */
const FLOORS = '.savebar, nr-cv-review .bar, nr-practice-call .keys > :last-child, nr-voice-agent .va-bar > :last-child';
/** The voice calls (practice, first interview) cover the page: he stays in front of them, calm. */
const CALL = 'nr-practice-call .call, nr-voice-agent .va';
/** The dark parts of the pages: over them he is drawn in chalk. */
const DARK = '.lp .dark, .auth-aside, main .hero, main .dk, ' + CALL;

const rnd = (a: number | [number, number]) => (Array.isArray(a) ? a[0] + Math.random() * (a[1] - a[0]) : a);
const ease = (k: number) => (k < 0.5 ? 2 * k * k : 1 - Math.pow(-2 * k + 2, 2) / 2);
const r1 = (n: number) => Math.round(n * 10) / 10;

const LN = 'stroke-linecap:round;stroke-linejoin:round;';
const STYLE: Record<PathKey | 'home' | 'homeAcc', string> = {
  bs: 'fill:var(--k);stroke:none',
  backFill: 'fill:var(--p);stroke:none',
  back: 'fill:none;stroke:var(--k);stroke-width:1.9;' + LN,
  accB: 'fill:var(--a);stroke:var(--k);stroke-width:1.3;stroke-linejoin:round',
  body: 'fill:none;stroke:var(--k);stroke-width:2.3;' + LN,
  feet: 'fill:var(--p);stroke:var(--k);stroke-width:2;' + LN,
  head: 'fill:var(--p);stroke:var(--k);stroke-width:2.3;' + LN,
  face: 'fill:none;stroke:var(--k);stroke-width:1.6;' + LN,
  dots: 'fill:var(--k);stroke:none',
  hands: 'fill:var(--p);stroke:var(--k);stroke-width:2;' + LN,
  frontFill: 'fill:var(--p);stroke:none',
  front: 'fill:none;stroke:var(--k);stroke-width:1.9;' + LN,
  fs: 'fill:var(--k);stroke:none',
  critter: 'fill:var(--p);stroke:var(--k);stroke-width:1.4;' + LN,
  accF: 'fill:var(--a);stroke:var(--k);stroke-width:1.3;stroke-linejoin:round',
  lead: 'fill:var(--k);stroke:none',
  fx: 'fill:none;stroke:var(--k);stroke-width:1.2;stroke-linecap:round;opacity:.75',
  home: 'fill:var(--p);stroke:var(--k);stroke-width:1.7;' + LN,
  homeAcc: 'fill:var(--a);stroke:var(--k);stroke-width:1.2;stroke-linejoin:round',
};
const BACK: PathKey[] = ['bs', 'backFill', 'back'];
const MID: PathKey[] = ['accB', 'body', 'feet', 'head', 'face', 'dots', 'hands'];
const FRONT: PathKey[] = ['frontFill', 'front', 'fs', 'critter', 'accF', 'lead', 'fx'];
const ENV: PathKey[] = ['bs', 'backFill', 'back', 'frontFill', 'front', 'fs', 'accF', 'lead', 'fx'];

/** One copy of the drawing: ink on paper, or chalk on the dark bands of the page. */
interface Layer {
  g: SVGGElement;
  env: Partial<Record<PathKey, SVGPathElement>>;
  home: SVGPathElement;
  homeAcc: SVGPathElement;
  char: SVGGElement;
  flip: SVGGElement;
  peek: SVGGElement;
  p: Partial<Record<PathKey, SVGPathElement>>;
  text: SVGTextElement;
}

@Component({
  selector: 'nr-mino',
  changeDetection: ChangeDetectionStrategy.OnPush,
  encapsulation: ViewEncapsulation.None,
  host: { '[class.nrm-tools]': 'tools()', '[class.nrm-top]': 'top()', '[class.nrm-see]': 'see()' },
  styles: `
    nr-mino .nrm { position: fixed; right: 0; bottom: 0; z-index: 40; pointer-events: none; overflow: visible;
      transition: opacity .15s ease, bottom .25s ease }
    nr-mino.nrm-see .nrm { opacity: .1 }
    nr-mino .nrm-off { display: none !important }
    nr-mino .nrm-btn { position: fixed; z-index: 41; display: grid; place-items: center; padding: 0; border: 1px solid #c9d3cc; border-radius: 50%;
      background: #fff; color: #182c25; cursor: pointer; box-shadow: 0 2px 8px rgba(18, 43, 38, .12) }
    nr-mino .nrm-x { left: 0; top: 0; width: 24px; height: 24px; opacity: 0; pointer-events: none; transition: opacity .18s ease }
    nr-mino.nrm-tools .nrm-x, nr-mino .nrm-x:focus-visible { opacity: 1; pointer-events: auto }
    nr-mino .nrm-x path { fill: none; stroke: currentColor; stroke-width: 1.6; stroke-linecap: round }
    nr-mino .nrm-back { width: 36px; height: 36px; right: 16px; bottom: 16px }
    nr-mino.nrm-top .nrm { z-index: 81 }
    nr-mino.nrm-top .nrm-btn { z-index: 82 }
    @media (pointer: coarse) { nr-mino .nrm-x { width: 32px; height: 32px } }
    @media (prefers-reduced-motion: reduce) { nr-mino .nrm, nr-mino .nrm-x { transition: none } }
    @media print { nr-mino { display: none } }
  `,
  template: `
    <svg #svg class="nrm" [class.nrm-off]="mini()" aria-hidden="true" focusable="false" [attr.width]="boxW" [attr.height]="boxH"></svg>
    @if (mini()) {
      <button type="button" class="nrm-btn nrm-back" (click)="restore()" aria-label="Faire revenir le personnage" title="Faire revenir le personnage">
        <svg viewBox="-14 -16 28 28" width="24" height="24" aria-hidden="true" focusable="false" fill="none" stroke="#182c25" stroke-linecap="round">
          <circle r="9.4" fill="#fbfcfa" stroke-width="1.8" /><path d="M-3 -9.2q-1-2.6-2.6-3.8M0 -9.5q.2-2.8.7-4.3M3 -9q1-2.3 2.3-3.4M-.6 3.5q2.4 2.2 4.8 0" stroke-width="1.4" />
          <circle cx="-1.1" cy="-1.2" r="1.25" fill="#182c25" stroke="none" /><circle cx="4.3" cy="-1.2" r="1.25" fill="#182c25" stroke="none" />
        </svg>
      </button>
    } @else {
      <button type="button" class="nrm-btn nrm-x" (click)="hide()" (pointerenter)="onX(true)" (pointerleave)="onX(false)" (focus)="showTools()" (blur)="hideTools(300)"
        aria-label="Masquer le personnage" title="Masquer le personnage">
        <svg viewBox="0 0 10 10" width="10" height="10" aria-hidden="true" focusable="false"><path d="M2 2l6 6M8 2l-6 6" /></svg>
      </button>
    }
  `,
})
export class Mino implements OnDestroy {
  /** The page's flag (route data) and its address. */
  readonly mode = input.required<CompanionMode>();
  readonly page = input.required<string>();

  protected readonly boxW = BOX_W;
  protected readonly boxH = BOX_H;
  protected readonly mini = signal(readHidden());
  /** « Masquer » shows: the pointer is on him, a tap on a phone, or the keyboard. */
  protected readonly tools = signal(false);
  /** A voice call is open: he stays in front of it. */
  protected readonly top = signal(false);
  /** A button or a field under him is in use: he turns almost transparent, so it can be read. */
  protected readonly see = signal(false);

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly toaster = inject(Toaster);
  private readonly injector = inject(Injector);
  private xEl: HTMLElement | null = null;
  private toolsT = 0;
  private overX = false;
  private wasOver = false;
  /** Where he stands on the screen (px), for the pointer and the clicks; off while he is away or hidden. */
  private box = { l: 0, t: 0, r: 0, b: 0, on: false };
  /** The pointer is on a button or a field under his drawing; the keyboard is in one. */
  private aimed = false;
  private typing = false;
  private inCall = false;
  private readonly rig = new Rig();
  private readonly envRig = new Rig();
  private layers: Layer[] = [];
  private clipL?: SVGPathElement;
  private clipD?: SVGPathElement;
  private readonly cache = new Map<Element, Record<string, string>>();

  private ready = false;
  private iv = 0;
  private toastT = 0;
  private t0 = Date.now();
  private hiddenAt = Date.now();
  private calm = false;
  private toastOn = false;
  private toasts = 0;
  private size: Size = 'full';
  private K = 1.1;
  private homeR = 56;
  private vw = 0;
  /** The bottom of his scene: the window's, or the top of the bar he stands on. */
  private vh = 0;
  private floor = 0;
  private list: Beh[] = BEHAVIORS;
  private zones: [number, string][] = [];
  private pageMode: CompanionMode = 'accueil';
  private path = '/';
  /** The page changed: measure it once it is drawn (its first frame comes after the navigation). */
  private pageAt = 0;
  private checks: number[] = [];
  private dirty = true;
  private bandsAt = 0;
  private dark = false;
  private resizeT = 0;
  private readonly motion = typeof matchMedia === 'function' ? matchMedia('(prefers-reduced-motion: reduce)') : null;

  // the engine's state, as on the canvas
  private readonly e = {
    x: 0, dir: -1, beh: null as Beh | null, si: 0, st: 0, sd: 1, fromX: 0, toX: 0, hidden: false,
    liftA: 0, liftB: 0, anchorX: -30, propBase: '', resume: null as { b: Beh; si: number } | null,
    mood: { energie: 0.62, curiosite: 0.66, malice: 0.45, fatigue: 0.3 } as Record<Mood, number>,
    goal: { energie: 0.6, curiosite: 0.6, malice: 0.45, fatigue: 0.35 } as Record<Mood, number>,
    goalAt: 0, last: {} as Record<string, number>, hist: [] as string[], lastBig: 0, ctx: 'hero',
    cur: { x: 0, y: 0, t: 0, inside: false, near: false, movedAt: 0, stillFired: true, lastNear: 0 },
    sY: 0, sT: 0, fastAt: 0,
    // his corner: one object chosen by the part of the page, and a sprout that grows as the visitor reads on
    env: { item: null as string | null, prop: '', snap: true, ramp: { a0: 0, a1: 0, t0: 0, d: 1 }, grow: 0.6, growTo: 0.6, wantItem: null as string | null, wantSince: 0 },
  };

  constructor() {
    effect(() => {
      const mode = this.mode(), page = this.page();
      untracked(() => this.goTo(mode, page));
    });
    // a notification: he ducks, it passes in front of him, then he stands up again
    effect(() => {
      const n = this.toaster.items().length;
      untracked(() => {
        if (n > this.toasts && this.ready) this.showToast();
        this.toasts = n;
      });
    });
    afterNextRender(() => this.boot());
  }

  ngOnDestroy(): void {
    this.stop();
    clearTimeout(this.toastT);
    clearTimeout(this.resizeT);
    clearTimeout(this.toolsT);
    document.removeEventListener('click', this.onClick);
    removeEventListener('scroll', this.onScroll);
    removeEventListener('resize', this.onResize);
    removeEventListener('pointermove', this.onMove);
    removeEventListener('mouseout', this.onOut);
    document.removeEventListener('visibilitychange', this.onVisibility);
    this.motion?.removeEventListener('change', this.onMotion);
    document.documentElement.classList.remove('nr-mino-room', 'nr-mino-off');
  }

  // ----- life cycle -----

  private boot(): void {
    this.calm = !!this.motion?.matches;
    this.motion?.addEventListener('change', this.onMotion);
    addEventListener('scroll', this.onScroll, { passive: true });
    addEventListener('resize', this.onResize, { passive: true });
    addEventListener('pointermove', this.onMove, { passive: true });
    addEventListener('mouseout', this.onOut, { passive: true });
    document.addEventListener('click', this.onClick);
    document.addEventListener('visibilitychange', this.onVisibility);
    this.ready = true;
    if (this.mini()) this.room();
    else this.wake(null);
  }

  /** Draws him (the first time), measures the page and starts the clock. */
  private wake(first: Beh | null): void {
    if (!this.layers.length) this.build();
    this.measure();
    this.setPage(first);
    this.pageAt = 0;
    this.render(Date.now());
    if (!document.hidden) this.run();
  }

  private run(): void {
    clearInterval(this.iv);
    this.hiddenAt = 0;
    this.iv = window.setInterval(() => this.frame(), 50);
  }

  private stop(): void {
    clearInterval(this.iv);
    this.iv = 0;
  }

  private goTo(mode: CompanionMode, page: string): void {
    if (mode === this.pageMode && page === this.path && this.ready) return;
    this.pageMode = mode;
    this.path = page;
    if (!this.ready || this.mini()) return;
    // measured at the next frames: the new page is drawn after the navigation
    this.pageAt = Date.now() + 60;
  }

  private frame(): void {
    const now = Date.now();
    if (this.pageAt && now >= this.pageAt) {
      this.pageAt = 0;
      this.measure();
      this.setPage(null);
      this.checks = [now + 400, now + 1500];
    }
    // the page may still move a little (pictures, fonts): measure it again twice
    if (this.checks.length && now >= this.checks[0]) {
      this.checks.shift();
      const was = this.size;
      this.measure();
      if (this.size !== was) this.setPage(null);
    }
    if (this.dirty || now > this.bandsAt) this.look();
    this.step(now);
    this.render(now);
  }

  // ----- the page around him -----

  /** Size mode (by the free margin), the parts of the home page, the drawing's scale. */
  private measure(): void {
    this.vw = document.documentElement.clientWidth || innerWidth;
    this.vh = innerHeight - this.floor;
    let right = 0;
    const inSpace = this.pageMode === 'espace';
    document.querySelectorAll<HTMLElement>(inSpace ? '.ws main' : '.lp .ctn, .gh, .auth-form > *, main .card').forEach((el) => {
      const r = el.getBoundingClientRect();
      if (!r.width) return;
      const pad = inSpace || el.matches('.ctn, .gh') ? parseFloat(getComputedStyle(el).paddingRight) || 0 : 0;
      right = Math.max(right, r.right - pad);
    });
    const free = right ? this.vw - right : 0;
    const size: Size = free >= 148 ? 'full' : free >= 116 ? 'rock' : 'small';
    this.size = size;
    this.K = size === 'small' ? 0.7 : 1.1;
    this.homeR = size === 'small' ? 40 : 56;
    const K = this.K;
    this.layers[0]?.g.ownerSVGElement?.setAttribute('viewBox', [-(BOX_W - this.homeR) / K, -(BOX_H - GROUND) / K, BOX_W / K, BOX_H / K].map(r1).join(' '));
    this.room();
    this.zones = [];
    if (this.path === '/')
      for (const [sel, ctx] of ZONES) {
        const el = document.querySelector(sel);
        if (el) this.zones.push([el.getBoundingClientRect().top + scrollY, ctx]);
      }
    this.refreshList();
    this.dirty = true;
  }

  /** The page keeps room for him, or for the button that brings him back: the rules are at the end of styles.css. */
  private room(): void {
    const c = document.documentElement.classList;
    c.toggle('nr-mino-room', !this.mini() && this.size === 'small');
    c.toggle('nr-mino-off', this.mini());
  }

  /** The top of what he stands on, from the bottom of the window (px); 0: nothing under him, he stands on the window's edge. */
  private findFloor(): void {
    let floor = 0;
    document.querySelectorAll(FLOORS).forEach((el) => {
      const r = el.getBoundingClientRect();
      // a page bar is behind the call that covers it
      if (this.inCall && !el.closest(CALL)) return;
      if (r.height && r.right > this.vw - 120 && Math.abs(innerHeight - r.bottom) < 40) floor = Math.max(floor, Math.round(innerHeight - r.top));
    });
    if (floor === this.floor) return;
    this.floor = floor;
    this.vh = innerHeight - floor;
    this.layers[0].g.ownerSVGElement!.style.bottom = floor + 'px';
  }

  /** What the visitor reads now, how far down the page, and the dark bands behind him. */
  private look(): void {
    const now = Date.now();
    this.dirty = false;
    this.bandsAt = now + 500;
    const e = this.e;
    const ctx = this.ctxNow();
    if (ctx !== e.ctx) e.ctx = ctx;
    // a voice call opens over the page: he comes in front of it and keeps still, so he never distracts from it
    const call = !!document.querySelector(CALL);
    if (call !== this.inCall) {
      this.inCall = call;
      this.top.set(call);
      e.resume = null;
      if (call && e.beh && (e.beh.big || e.beh.steps.some((s) => s.go !== undefined && s.go !== 0))) this.start(this.restBeh());
    }
    // someone writes in a field under him, or the keyboard is on a button there
    const f = document.activeElement;
    this.typing = !!f && f.matches(':focus-visible') && f.matches(TAKEN) && !this.host.contains(f) && this.covers(f.getBoundingClientRect());
    this.see.set(this.aimed || this.typing);
    this.findFloor();
    this.bands();
  }

  private ctxNow(): string {
    if (this.pageMode === 'perdu') return 'perdu';
    if (this.pageMode === 'dort') return 'connexion';
    // a page of a space: its section; the interview preparation sits among the applications, but it has the interview's door
    if (this.pageMode === 'espace') return /\/preparer$/.test(this.path) ? 'entretien' : SECTION_CTX[this.path.split('/')[2]] || 'hero';
    if (this.path !== '/') return PAGE_CTX[this.path] || 'apropos';
    const line = scrollY + innerHeight / 2;
    let ctx = 'hero';
    for (const z of this.zones) if (z[0] <= line) ctx = z[1];
    return ctx;
  }

  /** The dark parts of the page behind his box: there, he is drawn in chalk. */
  private bands(): void {
    if (!this.clipL || !this.clipD) return;
    const K = this.K, ox = this.vw - this.homeR, gy = this.vh - GROUND;
    const x0 = this.vw - BOX_W, y0 = this.vh - BOX_H;
    let holes = '', bg = '';
    document.querySelectorAll<HTMLElement>(DARK).forEach((el) => {
      const r = el.getBoundingClientRect();
      if (r.bottom <= y0 - 200 || r.top >= this.vh || r.right <= x0 || r.left >= this.vw) return;
      const a = [(r.left - ox) / K, (r.top - gy) / K, (r.right - ox) / K, (r.bottom - gy) / K].map(r1);
      holes += `M${a[0]} ${a[1]}H${a[2]}V${a[3]}H${a[0]}Z`;
      // a gradient has no colour of its own: his chalk keeps the dark paper it had
      const c = getComputedStyle(el).backgroundColor;
      if (!bg && c && c !== 'transparent' && !/,\s*0\)$/.test(c)) bg = c;
    });
    const dark = !!holes;
    this.set(this.clipL, 'd', 'M-3000 -3000H3000V3000H-3000Z' + holes);
    this.set(this.clipD, 'd', holes || 'M0 0');
    const [light, chalk] = this.layers;
    this.set(light.g, 'clip-path', dark ? 'url(#nrm-l)' : null);
    this.set(chalk.g, 'clip-path', dark ? 'url(#nrm-d)' : null);
    this.set(chalk.g, 'display', dark ? null : 'none');
    if (bg) chalk.g.style.setProperty('--p', bg);
    this.dark = dark;
  }

  // ----- his corner -----

  /** The object of his corner is there: not with his rock only, nor above the buttons of a call (a phone has no room). */
  private hasObject(): boolean {
    return this.size !== 'rock' && !(this.inCall && this.floor > 0);
  }

  private envNow(): number {
    const r = this.e.env.ramp;
    const k = clamp((Date.now() - r.t0) / r.d, 0, 1);
    return r.a0 + (r.a1 - r.a0) * ease(k);
  }

  private setCorner(item: string | null, snap: boolean): void {
    const env = this.e.env;
    env.item = item;
    env.prop = item || '';
    env.snap = snap;
    const a = (item && START[item]) || 0;
    env.ramp = { a0: a, a1: a, t0: 0, d: 1 };
  }

  private redrawBeh(to: string): Beh {
    const e = this.e;
    const steps: Step[] = [{ go: USEX }];
    if (e.env.item) steps.push({ pose: 'erase', env: '-' + e.env.item, face: 'focus', dir: -1, d: [1200, 1300] });
    steps.push({ pose: 'draw', env: to, envSet: START[to] || 0, face: 'focus', dir: -1, d: [1300, 1500] });
    steps.push({ pose: 'stand', face: 'proud', dir: -1, d: [500, 800] });
    steps.push({ go: 0 });
    return { id: 'coin', redraw: to, steps };
  }

  // ----- the engine -----

  /**
   * The wishes this page and this margin allow: no big scene on calm pages and on the work pages of a space (its home
   * has them all); with his rock only (a margin of 116 to 147 px), nothing wide next to the text and no corner object.
   * Smaller screens get them all.
   */
  private refreshList(): void {
    const quiet = this.pageMode === 'calme' || (this.pageMode === 'espace' && this.path.split('/').length > 2);
    const wide = (b: Beh) => b.steps.some((s) => s.go === 'anchor' || (typeof s.go === 'number' && s.go < -30));
    this.list = BEHAVIORS.filter((b) => {
      if (quiet && b.big) return false;
      if (this.size !== 'rock') return true;
      if (b.need && b.need !== 'cursor') return false;
      return !!b.only || !wide(b);
    });
  }

  private restBeh(): Beh {
    const e = this.e;
    const m = e.mood;
    const calm = this.calm;
    const steps: Step[] = [];
    if (Math.abs(e.x) > 6 && !calm) steps.push({ go: 0 });
    // on the sign-in pages he sleeps, and goes on sleeping
    if (e.ctx === 'connexion') return { id: 'repos', rest: 1, steps: [...steps, { pose: 'sleep', face: 'sleep', bubble: 'Zzz', d: [20000, 40000], hold: 1, rest: 1 }] };
    // he rests about 1 to 8 s, mostly standing
    const d: [number, number] = calm ? [9000, 16000] : [800 + 1800 * (1 - m.energie) + 1500 * m.fatigue, 2200 + 3600 * (1 - m.energie) + 2400 * m.fatigue];
    let p: Step = { pose: steps.length || Math.abs(e.x) <= 6 ? 'sit' : 'stand', face: 'calm' };
    if (!calm) {
      const r = Math.random();
      if (r < 0.15 + 0.2 * m.fatigue) p = { pose: 'sit', face: 'calm' };
      else if (r < 0.62) p = { pose: 'stand', face: 'calm' };
      else if (r < 0.72) p = { pose: 'swing', face: 'calm' };
      else if (r < 0.84) p = { pose: 'sit', face: 'smile', lookY: -0.7 };
      else p = { pose: 'stand', face: 'smile', look: 0.6 };
    }
    steps.push({ ...p, d, hold: 1, rest: 1 });
    return { id: 'repos', rest: 1, steps };
  }

  private scores(): { b: Beh; p: number }[] {
    const e = this.e;
    const now = Date.now();
    const ctx = e.ctx;
    const out: { b: Beh; s: number }[] = [];
    for (const b of this.list) {
      if (b.trig || !b.w) continue;
      if (b.only && b.only.indexOf(ctx) < 0) continue;
      if (!b.only && ctx === 'connexion') continue;
      if ((this.calm || this.inCall) && (b.big || b.steps.some((s) => s.go !== undefined && s.go !== 0))) continue;
      if (b.need === 'cursor' && !e.cur.inside) continue;
      if (b.need && b.need !== 'cursor') {
        // a corner scene needs its object to be there, in the right state
        if (e.env.item !== b.need) continue;
        const a = this.envNow();
        if (b.envMax !== undefined && a > b.envMax) continue;
        if (b.envMin !== undefined && a < b.envMin) continue;
      }
      if (b.cd && e.last[b.id] && now - e.last[b.id] < b.cd * 1000) continue;
      let s = b.w;
      if (b.mood) for (const k in b.mood) s *= Math.max(0.15, 1 + (b.mood[k as Mood] || 0) * (e.mood[k as Mood] - 0.5) * 1.6);
      if (b.ctx) s *= b.ctx.indexOf(ctx) >= 0 ? 3.2 : 0.3;
      if (ctx === 'perdu' && !b.only) s *= 0.35;
      if (e.hist.slice(0, 3).indexOf(b.id) >= 0) s *= 0.3;
      if (b.big && now - e.lastBig < 45000) s *= 0.1;
      out.push({ b, s });
    }
    const tot = out.reduce((a, o) => a + o.s, 0) || 1;
    return out.map((o) => ({ b: o.b, p: o.s / tot }));
  }

  private pick(): Beh {
    const list = this.scores();
    let r = Math.random();
    for (const o of list) {
      r -= o.p;
      if (r <= 0) return o.b;
    }
    return list.length ? list[0].b : this.restBeh();
  }

  private start(b: Beh): void {
    const e = this.e;
    // cut off while the interview door was open: it swings shut by itself
    if (e.beh && e.beh.need === 'porte' && e.env.item === 'porte' && this.envNow() > 0.05) e.env.ramp = { a0: this.envNow(), a1: 0, t0: Date.now(), d: 700 };
    if ((b.need && b.need !== 'cursor') || b.redraw) e.anchorX = ITEMX;
    e.beh = b;
    e.si = 0;
    this.startStep();
  }

  private startStep(): void {
    const e = this.e;
    const s = e.beh!.steps[e.si];
    const calm = this.calm;
    e.st = Date.now();
    e.hidden = !!s.hide;
    if (s.at !== undefined) e.x = s.at;
    if (s.from === 'right') e.x = OUT;
    if (s.go !== undefined) {
      const to = s.go === 'out' ? OUT : s.go === 'anchor' ? e.anchorX : s.go;
      e.fromX = e.x;
      e.toX = to;
      const dist = Math.abs(to - e.x);
      if (dist > 1) e.dir = to < e.x ? -1 : 1;
      const sp = s.fly ? 430 : s.run ? 170 : s.roll ? 150 : 70;
      e.sd = calm ? 300 : Math.max(220, (dist / sp) * 1000);
      if (calm) e.x = to;
    } else {
      e.fromX = e.toX = e.x;
      e.sd = rnd(s.d || [800, 1200]) * (calm ? 1.6 : 1);
      // standing still in his corner, he faces the page (a step can ask otherwise)
      if (s.dir) e.dir = s.dir;
      else if (s.rest || e.x < 8) e.dir = -1;
    }
    if (s.flip) e.dir = -e.dir;
    const env = e.env;
    if (s.env !== undefined) {
      env.prop = s.env;
      env.snap = false;
      env.item = s.env.charAt(0) === '-' ? null : s.env;
    }
    if (s.envSet !== undefined) env.ramp = { a0: s.envSet, a1: s.envSet, t0: 0, d: 1 };
    if (s.envTo !== undefined || s.envBy !== undefined) {
      const a = this.envNow();
      env.ramp = { a0: a, a1: s.envTo !== undefined ? s.envTo : a + (s.envBy || 0), t0: e.st, d: e.sd };
    }
    if (s.growBy) env.growTo = clamp(env.growTo + s.growBy, 0, 4);
    const base = (s.prop || '').replace(/^-/, '').replace(/open$|-broken$|-thrown$/, '');
    if (SCENE[base] && base !== e.propBase) e.anchorX = e.x + e.dir * 30;
    if (SCENE[base]) e.propBase = base;
    else if (!s.prop) e.propBase = '';
    if (Array.isArray(s.lift)) {
      e.liftA = s.lift[0];
      e.liftB = s.lift[1];
    } else e.liftA = e.liftB = s.lift || 0;
  }

  private advance(): void {
    const e = this.e;
    if (e.beh!.steps[e.si].go !== undefined) e.x = e.toX;
    e.si += 1;
    if (e.si >= e.beh!.steps.length) this.finish();
    else this.startStep();
  }

  private finish(): void {
    const e = this.e;
    const b = e.beh!;
    const now = Date.now();
    e.hidden = false;
    if (!b.rest) {
      e.last[b.id] = now;
      e.hist.unshift(b.id);
      if (e.hist.length > 6) e.hist.length = 6;
      if (b.big) e.lastBig = now;
      e.mood.fatigue = clamp(e.mood.fatigue + (b.big ? 0.12 : 0.05), 0, 1);
      e.mood.energie = clamp(e.mood.energie - (b.big ? 0.1 : 0.03), 0, 1);
    }
    if (/sieste|dort/.test(b.id)) {
      e.mood.fatigue = 0.12;
      e.mood.energie = clamp(e.mood.energie + 0.35, 0, 1);
    }
    if (e.resume && !b.rest) {
      const r = e.resume;
      e.resume = null;
      // interrupted, he takes it up again three times out of four, as if nothing had happened
      if (Math.random() < 0.75) {
        const steps: Step[] = (Math.abs(e.x) > 6 ? [{ go: 0 } as Step] : []).concat(r.b.steps.slice(r.si));
        this.start({ id: r.b.id, rest: r.b.rest, big: r.b.big, steps });
        return;
      }
    }
    this.start(b.rest ? this.pick() : this.restBeh());
  }

  private trigger(kind: Kind): void {
    const e = this.e;
    const now = Date.now();
    if (this.mini() || this.toastOn || !e.beh) return;
    if ((this.calm || this.inCall) && kind !== 'poke') return;
    if (e.ctx === 'connexion' && kind !== 'poke') return;
    const opts = this.list.filter((b) => b.trig === kind && !(b.cd && e.last[b.id] && now - e.last[b.id] < b.cd * 1000));
    if (!opts.length) return;
    if (kind === 'poke' && (e.hidden || Math.abs(e.x) > 100)) return;
    if (kind !== 'poke' && (e.beh.big || e.beh.trig)) return;
    // one time in six to two in five, he pretends he saw nothing
    if (kind !== 'poke' && Math.random() < 0.16 + (1 - e.mood.curiosite) * 0.25) return;
    const cur = e.beh.steps[e.si];
    if (cur && cur.hold && !cur.rest && !e.beh.trig) e.resume = { b: e.beh, si: e.si };
    e.mood.curiosite = clamp(e.mood.curiosite + 0.1, 0, 1);
    if (kind === 'poke') e.mood.malice = clamp(e.mood.malice + 0.15, 0, 1);
    this.start(opts[Math.floor(Math.random() * opts.length)]);
  }

  private step(now: number): void {
    const e = this.e;
    for (const k of MOODS) e.mood[k] = clamp(e.mood[k] + (e.goal[k] - e.mood[k]) * 0.004 + (Math.random() - 0.5) * 0.004, 0.03, 0.97);
    if (now > e.goalAt) {
      for (const k of MOODS) e.goal[k] = 0.2 + Math.random() * 0.6;
      e.goalAt = now + 25000 + Math.random() * 30000;
    }
    const c = e.cur;
    if (c.inside && c.near && !c.stillFired && now - c.movedAt > 2200) {
      c.stillFired = true;
      this.trigger('still');
    }
    if (e.beh) {
      const s = e.beh.steps[e.si];
      const k = clamp((now - e.st) / e.sd, 0, 1);
      // he speeds up and slows down a little instead of sliding at a constant speed
      const kk = 0.5 * k + 0.5 * (0.5 - 0.5 * Math.cos(Math.PI * k));
      if (s.go !== undefined && !this.calm) e.x = e.fromX + (e.toX - e.fromX) * kk;
      if (now - e.st >= e.sd) this.advance();
    }
    const env = e.env;
    if (this.size !== 'rock') {
      const want = CORNER[e.ctx];
      if (want && want !== env.item) {
        if (env.wantItem !== want) {
          env.wantItem = want;
          env.wantSince = now;
        }
        // the visitor stays in a new part of the page: he redraws his corner for it, when he is free
        if (this.calm) this.setCorner(want, true);
        else if (now - env.wantSince > 1200 && e.beh && (e.beh.rest || e.beh.small) && !e.beh.redraw) this.start(this.redrawBeh(want));
      }
    }
    const g = GROW[e.ctx] ?? 3;
    if (g > env.growTo) env.growTo = g;
    env.grow += clamp(env.growTo - env.grow, -0.025, 0.025);
  }

  private setPage(first: Beh | null): void {
    const e = this.e;
    e.ctx = this.ctxNow();
    e.resume = null;
    // a new page: his corner is already set for it, and the sprout starts at that page's size
    this.setCorner(this.size !== 'rock' ? CORNER[e.ctx] || e.env.item || CORNER['hero'] : null, true);
    e.env.grow = e.env.growTo = GROW[e.ctx] ?? 3;
    this.start(first || (e.ctx === 'connexion' ? DODO : this.restBeh()));
  }

  private showToast(): void {
    if (this.toastOn || this.mini() || !this.iv) return;
    const e = this.e;
    const cur = e.beh && e.beh.steps[e.si];
    if (cur && cur.hold && !cur.rest && !e.beh!.trig) e.resume = { b: e.beh!, si: e.si };
    this.toastOn = true;
    this.start(TOAST);
    clearTimeout(this.toastT);
    this.toastT = window.setTimeout(() => (this.toastOn = false), 4200);
  }

  // ----- what the visitor does -----

  protected poke(): void {
    this.trigger('poke');
  }

  protected hide(): void {
    this.mini.set(true);
    try {
      localStorage.setItem(KEY, 'off');
    } catch {
      // private mode: hidden for this visit only
    }
    this.stop();
    this.e.resume = null;
    clearTimeout(this.toolsT);
    this.tools.set(false);
    this.overX = this.wasOver = this.aimed = this.typing = false;
    this.see.set(false);
    this.box.on = false;
    this.xEl = null;
    this.room();
    this.focus('.nrm-back');
  }

  protected restore(): void {
    this.mini.set(false);
    try {
      localStorage.removeItem(KEY);
    } catch {
      // nothing kept
    }
    this.e.x = 0;
    this.wake(RETOUR);
    this.focus('.nrm-x');
  }

  /** « Masquer » shows, for a while (ms) or until the pointer leaves him. */
  protected showTools(ms = 0): void {
    clearTimeout(this.toolsT);
    this.toolsT = 0;
    if (!this.tools()) this.tools.set(true);
    if (ms) this.toolsT = window.setTimeout(() => this.hideTools(0), ms);
  }

  /** « Masquer » goes away after a short wait, unless the pointer or the keyboard is on it by then. */
  protected hideTools(ms: number): void {
    clearTimeout(this.toolsT);
    this.toolsT = window.setTimeout(() => {
      this.toolsT = 0;
      if (this.overX || this.wasOver || (this.xEl && document.activeElement === this.xEl)) return;
      this.tools.set(false);
    }, ms);
  }

  protected onX(over: boolean): void {
    this.overX = over;
    if (over) this.showTools();
    else this.hideTools(700);
  }

  private overMe(x: number, y: number): boolean {
    const b = this.box;
    return b.on && x >= b.l && x <= b.r && y >= b.t && y <= b.b;
  }

  /** Does his drawing (himself, his rock, the object of his corner) cover this part of the screen? */
  private covers(r: { left: number; top: number; right: number; bottom: number }): boolean {
    const K = this.K;
    const left = this.vw - this.homeR + Math.min(this.e.x, this.hasObject() ? ITEMX : 0) - 28 * K;
    const top = this.vh - GROUND - (96 + Math.max(this.e.liftA, this.e.liftB)) * K;
    return r.right > left && r.bottom > top && r.left < this.vw && r.top < this.vh;
  }

  /** The button that replaces the one just pressed keeps the keyboard focus. */
  private focus(sel: string): void {
    afterNextRender(() => this.host.querySelector<HTMLElement>(sel)?.focus(), { injector: this.injector });
  }

  private readonly onMove = (ev: PointerEvent) => {
    if (ev.pointerType !== 'mouse' || !this.iv) return;
    const x = ev.clientX, y = ev.clientY;
    // the pointer on a button or a field under him: he lets it show through, and does not offer « Masquer »
    const t = ev.target instanceof Element ? ev.target : null;
    const aimed = this.covers({ left: x, top: y, right: x, bottom: y }) && !!t?.closest(TAKEN) && !this.host.contains(t);
    if (aimed !== this.aimed) {
      this.aimed = aimed;
      this.see.set(aimed || this.typing);
    }
    // the pointer on him: « Masquer » shows; it leaves: the button stays a moment, time to reach it
    const over = !aimed && this.overMe(x, y);
    if (over !== this.wasOver) {
      this.wasOver = over;
      if (over) this.showTools();
      else this.hideTools(900);
    }
    const e = this.e;
    const c = e.cur;
    const now = Date.now();
    const dist = Math.hypot(x - (this.vw - this.homeR + e.x), y - (this.vh - GROUND - 64));
    const dt = Math.max(16, now - (c.t || 0));
    const sp = c.t ? (Math.hypot(x - c.x, y - c.y) / dt) * 1000 : 0;
    const was = c.near;
    c.near = dist < 250;
    if (c.near && !was) {
      if (now - c.lastNear > 20000) this.trigger('hello');
      else if (sp > 700) this.trigger('fast');
    }
    c.x = x;
    c.y = y;
    c.t = now;
    c.inside = true;
    c.movedAt = now;
    c.stillFired = false;
    if (c.near) c.lastNear = now;
  };

  private readonly onOut = (ev: MouseEvent) => {
    if (ev.relatedTarget) return;
    this.e.cur.inside = false;
    this.e.cur.near = false;
    this.aimed = false;
    this.see.set(this.typing);
    if (this.wasOver) {
      this.wasOver = false;
      this.hideTools(900);
    }
  };

  /**
   * A click or a tap on him: he reacts, and « Masquer » shows for a few seconds (a phone has no pointer to hover).
   * The drawing lets every click through, so a link or a button under him always gets its click: he only counts the rest.
   */
  private readonly onClick = (ev: MouseEvent) => {
    if (this.mini() || !this.iv || !this.overMe(ev.clientX, ev.clientY)) return;
    const t = ev.target instanceof Element ? ev.target : null;
    if (t && (t.closest(TAKEN) || t.closest('nr-mino'))) return;
    this.poke();
    this.showTools(3500);
  };

  private readonly onScroll = () => {
    const top = scrollY;
    const e = this.e;
    const now = Date.now();
    const dt = Math.max(16, now - e.sT);
    const v = (Math.abs(top - e.sY) / dt) * 1000;
    e.sY = top;
    e.sT = now;
    this.dirty = true;
    if (v > 2400 && now - e.fastAt > 1500 && this.iv) {
      e.fastAt = now;
      this.trigger('scroll');
    }
  };

  private readonly onResize = () => {
    clearTimeout(this.resizeT);
    this.resizeT = window.setTimeout(() => {
      if (this.mini() || !this.layers.length) return;
      const was = this.size;
      this.measure();
      if (this.size !== was) this.setPage(null);
    }, 200);
  };

  private readonly onVisibility = () => {
    if (this.mini() || !this.ready) return;
    if (document.hidden) {
      this.stop();
      this.hiddenAt = Date.now();
    } else if (!this.iv) {
      // the tab is back: everything takes up where it stopped
      const dt = this.hiddenAt ? Date.now() - this.hiddenAt : 0;
      const e = this.e;
      e.st += dt;
      this.t0 += dt;
      if (e.env.ramp.t0) e.env.ramp.t0 += dt;
      e.goalAt += dt;
      this.run();
    }
  };

  private readonly onMotion = () => {
    this.calm = !!this.motion?.matches;
    this.e.resume = null;
    if (this.iv) this.start(this.restBeh());
  };

  // ----- drawing -----

  private build(): void {
    const svg = this.host.querySelector('svg.nrm')!;
    const mk = <T extends SVGElement>(tag: string, parent: Element, attrs: Record<string, string> = {}): T => {
      const el = document.createElementNS(NS, tag) as T;
      for (const k in attrs) el.setAttribute(k, attrs[k]);
      parent.appendChild(el);
      return el;
    };
    const defs = mk('defs', svg);
    mk('rect', mk('clipPath', defs, { id: 'nrm-g' }), { x: '-400', y: '-900', width: '800', height: '900.6' });
    this.clipL = mk<SVGPathElement>('path', mk('clipPath', defs, { id: 'nrm-l' }), { 'clip-rule': 'evenodd' });
    this.clipD = mk<SVGPathElement>('path', mk('clipPath', defs, { id: 'nrm-d' }));
    const layer = (ink: string, paper: string): Layer => {
      const g = mk<SVGGElement>('g', svg, { style: `--k:${ink};--p:${paper};--a:#d7f968` });
      const envG = mk('g', g);
      const env: Layer['env'] = {};
      for (const k of ENV) env[k] = mk<SVGPathElement>('path', envG, { style: STYLE[k] });
      const home = mk<SVGPathElement>('path', g, { style: STYLE.home });
      const homeAcc = mk<SVGPathElement>('path', g, { style: STYLE.homeAcc });
      const char = mk<SVGGElement>('g', g);
      const flip = mk<SVGGElement>('g', char);
      const p: Layer['p'] = {};
      for (const k of BACK) p[k] = mk<SVGPathElement>('path', flip, { style: STYLE[k] });
      const peek = mk<SVGGElement>('g', flip);
      for (const k of MID) p[k] = mk<SVGPathElement>('path', peek, { style: STYLE[k] });
      for (const k of FRONT) p[k] = mk<SVGPathElement>('path', flip, { style: STYLE[k] });
      const text = mk<SVGTextElement>('text', char, { 'text-anchor': 'middle', style: "fill:var(--k);font:italic 400 14px 'Instrument Serif',Georgia,serif" });
      return { g, env, home, homeAcc, char, flip, peek, p, text };
    };
    this.layers = [layer('#182c25', '#fbfcfa'), layer('#eef3ea', '#10261f')];
  }

  /** Writes an attribute only when it changed (null removes it). */
  private set(el: Element, name: string, v: string | null): void {
    let o = this.cache.get(el);
    if (!o) this.cache.set(el, (o = {}));
    const s = v === null ? '\u0000' : v;
    if (o[name] === s) return;
    o[name] = s;
    if (v === null) el.removeAttribute(name);
    else el.setAttribute(name, v);
  }

  private render(now: number): void {
    if (!this.layers.length) return;
    const e = this.e;
    const K = this.K;
    const calm = this.calm;
    const t = now - this.t0;
    const s: Step = (e.beh && e.beh.steps[e.si]) || {};
    const k = e.sd ? clamp((now - e.st) / e.sd, 0, 1) : 1;
    const x = e.x;
    const lift = e.liftA + (e.liftB - e.liftA) * ease(k);
    let pose = s.pose || 'stand';
    if (s.go !== undefined && !calm) pose = s.pose && s.pose !== 'stand' ? s.pose : s.fly ? 'plane' : s.roll ? 'roll' : s.run ? 'run' : 'walk';
    const c = e.cur;
    const ox = this.vw - this.homeR;
    const gy = this.vh - GROUND;
    const follow = c.inside && (s.look === 'c' || (s.look === undefined && c.near && e.mood.curiosite > 0.4));
    const look = follow ? clamp(((c.x - (ox + x)) * e.dir) / 320, -1, 1) : typeof s.look === 'number' ? s.look : 0;
    const lookY = s.lookY !== undefined ? s.lookY : follow ? clamp((c.y - (gy - 69 - lift * K)) / 320, -1, 1) : 0;
    const amount = s.amt === 1 ? k : s.amt === -1 ? 1 - k : s.amt === 2 ? 1 : 0;
    const me: Look = { pose, face: s.face || 'calm', prop: s.prop || '', look, lookY, dir: e.dir, lift, gag: s.gag || '', bubble: s.bubble || '', amount, anchor: ((e.anchorX - x) * e.dir) / K, body: !e.hidden, still: calm };
    const ch = this.rig.draw(me, t);
    const envOn = this.hasObject() && !!e.env.prop;
    const en = envOn ? this.envRig.draw({ pose: 'stand', face: 'calm', prop: e.env.prop, look: 0, lookY: 0, dir: 1, lift: 0, gag: '', bubble: '', amount: this.envNow(), anchor: ITEMX / K, body: false, still: calm, snap: e.env.snap }, t) : null;
    const co = corner(e.env.grow, t, calm);
    for (const L of this.dark ? this.layers : this.layers.slice(0, 1)) {
      for (const key of ENV) this.set(L.env[key]!, 'd', en ? en.d[key] : 'M0 0');
      if (en) {
        this.set(L.env.backFill!, 'fill-opacity', String(r2(en.fillOp)));
        this.set(L.env.frontFill!, 'fill-opacity', String(r2(en.fillOp)));
        this.set(L.env.bs!, 'fill-opacity', String(r2(en.solidOp)));
        this.set(L.env.fs!, 'fill-opacity', String(r2(en.solidOp)));
      }
      this.set(L.home, 'd', co ? co.home : 'M0 0');
      this.set(L.homeAcc, 'd', co ? co.homeAcc : 'M0 0');
      this.set(L.char, 'transform', `translate(${r1(x / K)} 0)`);
      this.set(L.flip, 'transform', ch.flip);
      this.set(L.peek, 'clip-path', ch.clip ? 'url(#nrm-g)' : null);
      for (const key of BACK) this.set(L.p[key]!, 'd', ch.d[key]);
      for (const key of MID) this.set(L.p[key]!, 'd', ch.d[key]);
      for (const key of FRONT) this.set(L.p[key]!, 'd', ch.d[key]);
      this.set(L.p.backFill!, 'fill-opacity', String(r2(ch.fillOp)));
      this.set(L.p.frontFill!, 'fill-opacity', String(r2(ch.fillOp)));
      this.set(L.p.bs!, 'fill-opacity', String(r2(ch.solidOp)));
      this.set(L.p.fs!, 'fill-opacity', String(r2(ch.solidOp)));
      this.set(L.p.accF!, 'fill-opacity', String(r2(ch.accOp)));
      if (L.text.textContent !== ch.bubble) L.text.textContent = ch.bubble;
      this.set(L.text, 'x', String(ch.bx));
      this.set(L.text, 'y', String(ch.by));
    }
    // where he stands, for the pointer and the clicks: his body and his head, while he is in his corner and visible
    const bw = Math.max(30, 34 * K);
    const b = this.box;
    b.l = ox + x - bw / 2;
    b.r = b.l + bw;
    b.t = gy - (92 + lift) * K;
    b.b = gy + 2;
    b.on = !e.hidden && x < 60 && pose !== 'peek';
    if (!b.on && this.tools() && !this.overX && !this.toolsT) this.hideTools(400);
    // « Masquer » waits at the top right of his head; it stays put while it shows, so it never runs away from the pointer
    this.xEl ??= this.host.querySelector<HTMLElement>('.nrm-x');
    if (this.xEl && !this.tools()) {
      const size = this.xEl.offsetWidth || 24;
      const left = clamp(ox + x + 20 * K - size / 2, 4, this.vw - size - 4);
      const top = clamp(gy - (90 + lift) * K - size / 2, 4, this.vh - size - 4);
      this.xEl.style.transform = `translate(${r1(left)}px, ${r1(top)}px)`;
    }
  }
}

const r2 = (n: number) => Math.round(n * 100) / 100;

function readHidden(): boolean {
  try {
    return localStorage.getItem(KEY) === 'off';
  } catch {
    return false;
  }
}
