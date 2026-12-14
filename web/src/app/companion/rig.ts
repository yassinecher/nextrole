// Mino's drawing: a line figure made of a few SVG paths, rebuilt at each frame (20 a second at most).
// Ported from the approved canvas (Mino, version 2): the same poses, faces, objects and corner.
// Units: rig units, 0,0 is the ground under him; the page scales them (1 unit = K px).

type Pt = [number, number];

const R = Math.PI / 180;
const TAU = Math.PI * 2;
const r1 = (n: number) => Math.round(n * 10) / 10;
const P = (p: Pt) => r1(p[0]) + ' ' + r1(p[1]);
export const clamp = (v: number, a: number, b: number) => Math.max(a, Math.min(b, v));
const hsh = (a: number, b: number) => {
  const x = Math.sin(a * 127.1 + b * 311.7) * 43758.5453;
  return (x - Math.floor(x)) * 2 - 1;
};
const dn = (o: Pt, a: number, l: number): Pt => [o[0] + Math.sin(a * R) * l, o[1] + Math.cos(a * R) * l];
const up = (o: Pt, a: number, l: number): Pt => [o[0] + Math.sin(a * R) * l, o[1] - Math.cos(a * R) * l];
const rot = (p: Pt, a: number, o: Pt): Pt => {
  const c = Math.cos(a * R), s = Math.sin(a * R), x = p[0] - o[0], y = p[1] - o[1];
  return [o[0] + x * c - y * s, o[1] + x * s + y * c];
};
const add = (a: Pt, b: Pt): Pt => [a[0] + b[0], a[1] + b[1]];
const mid = (a: Pt, b: Pt): Pt => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
const tf = (pts: Pt[], o: Pt, ang: number, sc = 1): Pt[] =>
  pts.map((p) => {
    const q = rot([p[0] * sc, p[1] * sc], ang, [0, 0]);
    return [o[0] + q[0], o[1] + q[1]];
  });

function ik(S: Pt, T: Pt, a: number, b: number, bend: number): [Pt, Pt] {
  let dx = T[0] - S[0], dy = T[1] - S[1];
  let d = Math.hypot(dx, dy);
  const mx = a + b - 0.05;
  if (d > mx) {
    dx *= mx / d;
    dy *= mx / d;
    d = mx;
  }
  if (d < 0.5) {
    d = 0.5;
    dx = 0.5;
    dy = 0;
  }
  const A = Math.acos(clamp((a * a + d * d - b * b) / (2 * a * d), -1, 1));
  const ang = Math.atan2(dy, dx) - bend * A;
  return [[S[0] + Math.cos(ang) * a, S[1] + Math.sin(ang) * a], [S[0] + dx, S[1] + dy]];
}

/** A pen that trembles a little, the same way for the same seed: the line « boils » when the seed changes. */
class Pen {
  d = '';
  private i = 0;
  constructor(private readonly s: number, private readonly a: number) {}
  j(): number {
    this.i += 1;
    return hsh(this.s * 7.13 + 1, this.i) * this.a;
  }
  line(pts: Pt[]): this {
    let d = 'M' + P(pts[0]);
    for (let i = 1; i < pts.length; i++) {
      const p = pts[i - 1], q = pts[i], dx = q[0] - p[0], dy = q[1] - p[1], L = Math.hypot(dx, dy) || 1, k = this.j();
      d += 'Q' + P([(p[0] + q[0]) / 2 - (dy / L) * k, (p[1] + q[1]) / 2 + (dx / L) * k]) + ' ' + P(q);
    }
    this.d += d;
    return this;
  }
  curve(pts: Pt[]): this {
    let d = 'M' + P(pts[0]);
    if (pts.length === 2) d += 'L' + P(pts[1]);
    for (let i = 1; i < pts.length - 1; i++)
      d += 'Q' + P([pts[i][0] + this.j() * 0.5, pts[i][1] + this.j() * 0.5]) + ' ' + P(i === pts.length - 2 ? pts[i + 1] : mid(pts[i], pts[i + 1]));
    this.d += d;
    return this;
  }
  loop(c: Pt, rx: number, ry: number, tilt = 0, n = 9, over = 1.12): this {
    const pts: Pt[] = [];
    const m = Math.ceil(n * over) + 1;
    for (let i = 0; i <= m; i++) {
      const a = ((360 * i) / n) * R;
      const w = 1 + this.j() * 0.05;
      pts.push(add(c, rot([Math.cos(a) * rx * w, Math.sin(a) * ry * w], tilt, [0, 0])));
    }
    let d = 'M' + P(mid(pts[0], pts[1]));
    for (let i = 1; i < pts.length - 1; i++) d += 'Q' + P(pts[i]) + ' ' + P(mid(pts[i], pts[i + 1]));
    this.d += d;
    return this;
  }
  dot(c: Pt, rx: number, ry: number): this {
    this.d += 'M' + P([c[0] - rx, c[1]]) + 'A' + r1(rx) + ' ' + r1(ry) + ' 0 1 0 ' + P([c[0] + rx, c[1]]) + 'A' + r1(rx) + ' ' + r1(ry) + ' 0 1 0 ' + P([c[0] - rx, c[1]]) + 'Z';
    return this;
  }
  poly(pts: Pt[]): this {
    this.line(pts.concat([pts[0]]));
    this.d += 'Z';
    return this;
  }
}

/** The first k (0 to 1) of a path, to draw an object stroke by stroke. */
function trimD(d: string, k: number): string {
  if (!d) return 'M0 0';
  if (k >= 0.999) return d;
  if (k <= 0.001) return 'M0 0';
  const tk = d.match(/[MLQAZ]|-?\d*\.?\d+/g) || [];
  const segs: { c: string; a?: Pt; b: Pt; q?: Pt; r?: Pt; f?: number[]; l: number }[] = [];
  let i = 0, cmd = '', cur: Pt = [0, 0], st: Pt = [0, 0], tot = 0;
  const num = () => +tk[i++];
  const pt = (): Pt => [num(), num()];
  while (i < tk.length) {
    if (/[MLQAZ]/.test(tk[i])) {
      cmd = tk[i++];
      if (cmd === 'Z') {
        segs.push({ c: 'Z', a: cur, b: st, l: Math.hypot(st[0] - cur[0], st[1] - cur[1]) });
        cur = st;
      }
      continue;
    }
    if (cmd === 'M') {
      cur = st = pt();
      segs.push({ c: 'M', b: cur, l: 0 });
    } else if (cmd === 'L') {
      const b = pt();
      segs.push({ c: 'L', a: cur, b, l: Math.hypot(b[0] - cur[0], b[1] - cur[1]) });
      cur = b;
    } else if (cmd === 'Q') {
      const q = pt(), b = pt();
      segs.push({ c: 'Q', a: cur, q, b, l: (Math.hypot(b[0] - cur[0], b[1] - cur[1]) + Math.hypot(q[0] - cur[0], q[1] - cur[1]) + Math.hypot(b[0] - q[0], b[1] - q[1])) / 2 });
      cur = b;
    } else if (cmd === 'A') {
      const rx = num(), ry = num(), f = [num(), num(), num()], b = pt();
      segs.push({ c: 'A', r: [rx, ry], f, b, l: (Math.PI * (rx + ry)) / 2 });
      cur = b;
    } else i++;
  }
  for (const s of segs) tot += s.l;
  let left = k * tot, out = '';
  const lerp = (a: Pt, b: Pt, t: number): Pt => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
  for (const s of segs) {
    if (s.c === 'M') {
      out += 'M' + P(s.b);
      continue;
    }
    if (s.l <= left) {
      left -= s.l;
      out += s.c === 'Z' ? 'Z' : s.c === 'L' ? 'L' + P(s.b) : s.c === 'Q' ? 'Q' + P(s.q!) + ' ' + P(s.b) : 'A' + r1(s.r![0]) + ' ' + r1(s.r![1]) + ' ' + s.f!.join(' ') + ' ' + P(s.b);
      continue;
    }
    const t = left / (s.l || 1);
    if (s.c === 'L' || s.c === 'Z') out += 'L' + P(lerp(s.a!, s.b, t));
    else if (s.c === 'Q') {
      const m1 = lerp(s.a!, s.q!, t), m2 = lerp(s.q!, s.b, t);
      out += 'Q' + P(m1) + ' ' + P(lerp(m1, m2, t));
    }
    break;
  }
  return out || 'M0 0';
}

function pencil(a: Pt, b: Pt, w: number): Pt[] {
  const dx = b[0] - a[0], dy = b[1] - a[1], L = Math.hypot(dx, dy) || 1;
  const ux = dx / L, uy = dy / L, nx = (-uy * w) / 2, ny = (ux * w) / 2;
  const cut: Pt = [b[0] - ux * 3.2, b[1] - uy * 3.2];
  return [[a[0] + nx, a[1] + ny], [cut[0] + nx, cut[1] + ny], b, [cut[0] - nx, cut[1] - ny], [a[0] - nx, a[1] - ny]];
}
function lead(a: Pt, b: Pt, w: number): Pt[] {
  const dx = b[0] - a[0], dy = b[1] - a[1], L = Math.hypot(dx, dy) || 1;
  const ux = dx / L, uy = dy / L, nx = (-uy * w) / 2, ny = (ux * w) / 2;
  const c: Pt = [b[0] - ux * 1.4, b[1] - uy * 1.4];
  return [[c[0] + nx * 0.42, c[1] + ny * 0.42], b, [c[0] - nx * 0.42, c[1] - ny * 0.42]];
}
function mitten(pen: Pen, e: Pt, h: Pt): void {
  const dx = h[0] - e[0], dy = h[1] - e[1], L = Math.hypot(dx, dy) || 1;
  pen.loop([h[0] + (dx / L) * 2.2, h[1] + (dy / L) * 2.2], 3.2, 2.2, Math.atan2(dy, dx) / R, 8, 1.08);
}

type Flags = Record<string, number>;
const PER: Flags = { walk: 720, run: 450, swing: 1700, wave: 650, lasso: 900, climb: 760, talk: 1300, write: 520, jump: 450, scratch: 420, lying: 1100, umbrella: 1400, telescope: 3200, draw: 700, erase: 600, sleep: 3000, knock: 520, tie: 700, erasefoot: 600, drawfoot: 700, throw: 1800, speak: 1300, point: 2200 };
// objects of his corner: they take a little longer to draw
const ENVP: Flags = { lanterne: 1, boite: 1, 'chevalet-portrait': 1, 'chevalet-lignes': 1, 'chevalet-play': 1, pied: 1, porte: 1, panneau: 1, livres: 1 };
// how long the body takes to glide from one pose to the next
const SNAPP: Flags = { jump: 1, trip: 1, throw: 1 };
const SLOWP: Flags = { lying: 1, sleep: 1, hammock: 1, peek: 1 };
function blendDur(a: string, b: string): number {
  if (!a) return 1;
  if (SNAPP[a] || SNAPP[b]) return 150;
  if (SLOWP[a] || SLOWP[b]) return 480;
  if (a === 'walk' || a === 'run' || b === 'walk' || b === 'run') return 220;
  return 340;
}
const PENCIL: Flags = { draw: 1, erase: 1, write: 1, erasefoot: 1, drawfoot: 1 };
const BIG: Flags = { ladder: 1, door: 1, dooropen: 1, hammock: 1, mirror: 1, umbrella: 1 };
const NOFILL: Flags = { ladder: 1, hammock: 1, 'hammock-broken': 1, rope: 1, 'rope-thrown': 1, dooropen: 1 };

// A limb: [angle, bend] from its root, or a point to reach (to, or on the head, or at the neck).
type Limb = [number, number] | { to?: Pt; head?: Pt; neck?: Pt; b: number };
interface Cfg { hip: Pt; lean: number; tilt: number; arms: Limb[]; legs: Limb[]; rot: number; piv: Pt }

function minoPose(n: string, ph: number, br: number, anchor: number, prop: string): Cfg {
  const cfg = minoPose0(n, ph, br, anchor);
  if (prop === 'cursor' && (n === 'carry' || n === 'run' || n === 'walk')) cfg.arms = [[-142, -26], [142, 26]];
  return cfg;
}
function minoPose0(n: string, ph: number, br: number, anchor: number): Cfg {
  const s = Math.sin(ph * TAU), c = Math.cos(ph * TAU);
  const P0: Cfg = { hip: [0, -28 + br * 0.3], lean: br * 0.8, tilt: br * 0.6, arms: [[-17 + br * 1.4, 12], [16 - br * 1.4, 14]], legs: [[-7, 3], [7, 3]], rot: 0, piv: [0, 0] };
  const sit: Partial<Cfg> = { hip: [-1, -15], lean: -3 + br * 0.5, tilt: 3 + br * 0.4, arms: [{ to: [9, -17], b: -1 }, { to: [14, -19], b: -1 }], legs: [[80, 88], [92, 80]] };
  const crouch: Partial<Cfg> = { hip: [0, -17], lean: 22, tilt: 4, arms: [{ to: [12, -14], b: -1 }, { to: [15, -13], b: -1 }], legs: [{ to: [-5, 0], b: 1 }, { to: [8, 0], b: 1 }] };
  const A = (o: Partial<Cfg>): Cfg => Object.assign({}, P0, o);
  const S = (o: Partial<Cfg>): Cfg => Object.assign({}, P0, sit, o);
  switch (n) {
    case 'walk': return A({ hip: [0, -26.2 - 1.6 * Math.abs(c)], lean: 5, tilt: -3, arms: [[18 * s, 22], [-18 * s, 22]], legs: [[-24 * s, 6 + 22 * Math.max(0, -c)], [24 * s, 6 + 22 * Math.max(0, c)]] });
    case 'run': return A({ hip: [0, -24.5 - 3 * Math.abs(c)], lean: 15, tilt: -9, arms: [[42 * s, 85], [-42 * s, 85]], legs: [[-38 * s, 14 + 55 * Math.max(0, -c)], [38 * s, 14 + 55 * Math.max(0, c)]] });
    case 'sit': return S({});
    case 'swing': return S({ tilt: 3 + 2.5 * s, legs: [[80, 88 + 22 * s], [92, 80 - 22 * s]] });
    case 'perch': return S({ tilt: 4 + 2 * s, legs: [[80, 88 + 20 * s], [92, 80 - 20 * s]] });
    case 'read': return S({ tilt: 15, lean: -1, arms: [{ to: [5, -31], b: -1 }, { to: [12, -30], b: -1 }] });
    case 'sleep': return S({ lean: -6 + br * 0.6, tilt: 24 + br, arms: [{ to: [8, -17], b: -1 }, { to: [10, -16.5], b: -1 }] });
    case 'drink': return A({ tilt: -9 - 5 * Math.max(0, s), arms: [P0.arms[0], { head: [7, 8], b: -1 }] });
    case 'stretch': return A({ hip: [0, -28.6], lean: -3, tilt: -13, arms: [[-132, -33], [132, 33]], legs: [[-8, 1], [8, 1]] });
    case 'look': return A({ lean: 7, tilt: -5, arms: [{ to: [-9, -26], b: 1 }, { to: [-6, -25], b: 1 }] });
    case 'wave': return A({ tilt: -4, arms: [P0.arms[0], [112, 43 + 15 * s]] });
    case 'scratch': return A({ tilt: 6, arms: [[-128, 300 + 6 * s], P0.arms[1]] });
    case 'trip': return A({ rot: -30, piv: [-6, 0], arms: [[205, 25], [150, -20]], legs: [[-6, 0], [55, 12]], tilt: -8 });
    case 'lying': return A({ hip: [10, -3.5], rot: -90, piv: [10, -3.5], tilt: 50, lean: 0, arms: [[175, 12], [18, 10]], legs: [[100 + 8 * s, 22], [70 - 8 * s, 32]] });
    case 'crouch': return A(crouch);
    case 'jump': return A({ hip: [0, -31 - 8 * Math.abs(Math.sin(ph * Math.PI))], lean: -2, tilt: -8, arms: [[-140, -25], [140, 25]], legs: [[-22, 44], [26, 52]] });
    case 'peek': return A({ tilt: -6, arms: [{ to: [-14, -54], b: 1 }, { to: [14, -54], b: -1 }] });
    case 'write': return A({ lean: 4, tilt: 16, arms: [{ to: [3, -37], b: -1 }, { to: [7.5 + 1.3 * s, -38.5 + 0.8 * c], b: -1 }] });
    case 'carry': return A({ tilt: -6 });
    case 'map': return A({ tilt: 10, arms: [{ to: [-7, -40], b: -1 }, { to: [13, -40], b: -1 }] });
    case 'draw': {
      const ax = clamp(anchor, 12, 22);
      return A({ lean: 8, tilt: 8, arms: [[-16, 16], { to: [ax + 3.5 * c, -40 + 3.5 * Math.sin(ph * TAU * 2)], b: -1 }], legs: [[-9, 4], [10, 6]] });
    }
    case 'erase': {
      const ax = clamp(anchor, 12, 22);
      return A({ lean: 8, tilt: 8, arms: [[-16, 16], { to: [ax + 2.5 * s, -40], b: -1 }], legs: [[-9, 4], [10, 6]] });
    }
    case 'erasefoot':
    case 'drawfoot': return A({ hip: [-2, -25], lean: 32, tilt: 22, arms: [[-25, 20], { to: [10 + 1.5 * s, -4], b: -1 }], legs: [{ to: [-6, 0], b: 1 }, { to: [9, 0], b: 1 }] });
    case 'climb': return A({ tilt: -4, arms: [{ to: [-9, -74 + 4 * s], b: 1 }, { to: [9, -74 - 4 * s], b: -1 }], legs: [{ to: [-5, -2 - 6 * Math.max(0, s)], b: -1 }, { to: [5, -2 - 6 * Math.max(0, -s)], b: 1 }] });
    case 'hammock': return A({ hip: [14, -15], rot: -90, piv: [14, -15], tilt: 40, lean: 0, arms: [[160, -60], [-90, 4]], legs: [[5, 3], [-80, 4]] });
    case 'telescope': return A({ lean: 4, tilt: -2, arms: [{ head: [16, -1], b: -1 }, { head: [8, 3], b: -1 }] });
    case 'umbrella': return A({ tilt: -6, arms: [P0.arms[0], { to: [15, -45], b: -1 }] });
    case 'lasso': return A({ tilt: -10, arms: [P0.arms[0], [118, 50 + 8 * s]], legs: [[-10, 3], [10, 3]] });
    case 'throw': return A({ lean: 12, tilt: -4, arms: [[-45, 12], [118, -8]], legs: [[-16, 4], [20, 22]] });
    case 'tie': return A({ tilt: -7, arms: [{ neck: [-1, 2.5 + 1.2 * s], b: 1 }, { neck: [3, 1.5 - 1.2 * s], b: -1 }] });
    case 'knock': return A({ lean: 4, arms: [P0.arms[0], { to: [15, -41 + 3 * Math.max(0, s)], b: -1 }] });
    case 'bow': return A({ hip: [-6, -27], lean: 40, tilt: 18, arms: [[4, 4], { to: [4, -25], b: -1 }], legs: [[10, 3], [17, 4]] });
    case 'reach': return A({ lean: 7, tilt: 2, arms: [P0.arms[0], { to: [17, -36], b: -1 }] });
    case 'reachup': return A({ lean: 3, tilt: -8, arms: [P0.arms[0], { to: [14, -50], b: -1 }] });
    case 'water': return A({ lean: 7, tilt: 12, arms: [[-14, 14], { to: [15, -31], b: -1 }] });
    case 'point': return A({ tilt: -3, arms: [P0.arms[0], [100 + 4 * s, 8]] });
    case 'speak': return A({ tilt: -4 + 2 * s, arms: [[-40 - 22 * s, 40 + 16 * s], { to: [9, -49.5], b: -1 }] });
    case 'lookup': return A({ lean: -4, tilt: -16, arms: [[-20, 10], [20, 12]] });
    default: return A({});
  }
}

type Joints = Record<'hip' | 'neck' | 'sho' | 'hc' | 'eB' | 'hB' | 'eF' | 'hF' | 'kB' | 'fB' | 'kF' | 'fF', Pt>;
interface Skel { J: Joints; ha: number; fa: number }

// skeleton in body space, so two poses can be mixed joint by joint
function skeleton(cfg: Cfg, pose: string, lift: number): Skel {
  const hip = cfg.hip;
  const neck = up(hip, cfg.lean, 20);
  const sho = up(hip, cfg.lean, 18);
  const ha0 = cfg.lean + cfg.tilt;
  const hc = up(neck, ha0, 12);
  const head = (o: Pt): Pt => {
    const q = rot(o, ha0, [0, 0]);
    return [hc[0] + q[0], hc[1] + q[1]];
  };
  const limb = (spec: Limb, root: Pt, a: number, b: number): [Pt, Pt] => {
    if (Array.isArray(spec)) {
      const e = dn(root, spec[0], a);
      return [e, dn(e, spec[0] + spec[1], b)];
    }
    let to = spec.to ?? root;
    if (spec.head) to = head(spec.head);
    if (spec.neck) to = [neck[0] + spec.neck[0], neck[1] + spec.neck[1]];
    return ik(root, to, a, b, spec.b || 1);
  };
  const legSpec = (spec: Limb): [Pt, Pt] => {
    if (Array.isArray(spec)) {
      const k = dn(hip, spec[0], 14);
      return [k, dn(k, spec[0] - spec[1], 14)];
    }
    return ik(hip, spec.to ?? hip, 14, 14, spec.b || 1);
  };
  const aB = limb(cfg.arms[0], sho, 14, 13);
  const aF = limb(cfg.arms[1], sho, 14, 13);
  const lB = legSpec(cfg.legs[0]);
  const lF = legSpec(cfg.legs[1]);
  const drop = pose === 'peek' ? 52 : 0;
  const T = (p: Pt): Pt => {
    const q = cfg.rot ? rot(p, cfg.rot, cfg.piv) : p;
    return [q[0], q[1] - lift + drop];
  };
  return {
    J: { hip: T(hip), neck: T(neck), sho: T(sho), hc: T(hc), eB: T(aB[0]), hB: T(aB[1]), eF: T(aF[0]), hF: T(aF[1]), kB: T(lB[0]), fB: T(lB[1]), kF: T(lF[0]), fF: T(lF[1]) },
    ha: ha0 + (cfg.rot || 0),
    fa: cfg.rot || 0,
  };
}
function mixSkel(a: Skel, b: Skel, e: number): Skel {
  const J = {} as Joints;
  for (const k in b.J) {
    const key = k as keyof Joints;
    J[key] = [a.J[key][0] + (b.J[key][0] - a.J[key][0]) * e, a.J[key][1] + (b.J[key][1] - a.J[key][1]) * e];
  }
  return { J, ha: a.ha + (b.ha - a.ha) * e, fa: a.fa + (b.fa - a.fa) * e };
}

/** His corner: the rock he sits on, two tufts, and a sprout that grows (g, 0 to 4) as the visitor reads on. */
export function corner(g: number, t: number, still: boolean): { home: string; homeAcc: string } {
  const hp = new Pen(1, 0.35), acc = new Pen(2, 0.2);
  hp.poly([[-16, 0], [-15.2, -5.8], [-11.6, -11.2], [-4.6, -14.4], [4.4, -14.2], [11.6, -11], [15.4, -5.4], [16.4, 0]]);
  hp.line([[-7.2, -2.4], [-4.6, -6.6]]);
  hp.line([[5.4, -9.8], [9.4, -7.4]]);
  hp.loop([21.5, -1.5], 2.6, 1.6, 0, 7, 1.08);
  hp.line([[-52, 0.2], [-37, 0]]);
  hp.line([[26, 0], [44, 0.3]]);
  const tuft = (x0: number) => {
    hp.curve([[x0 - 2, 0], [x0 - 2.4, -2.6], [x0 - 3.6, -4.4]]);
    hp.curve([[x0, 0], [x0 + 0.2, -3.2], [x0 + 0.5, -5.6]]);
    hp.curve([[x0 + 2, 0], [x0 + 2.8, -2.4], [x0 + 3.8, -4.2]]);
  };
  tuft(-44);
  tuft(31);
  const s0 = -30;
  g = clamp(g, 0, 4);
  if (g < 0.35) {
    hp.curve([[s0 - 4.4, 0.2], [s0, -2], [s0 + 4.4, 0.2]]);
    return { home: hp.d, homeAcc: 'M0 0' };
  }
  const h = 4 + 5.4 * g;
  const sway = still ? 0 : Math.sin(t / 900) * 1.8;
  const at = (f: number): Pt => [s0 + 0.3 * f + sway * f * f, -h * f];
  const top = at(1);
  hp.curve([[s0, 0], [s0 + 0.9, -h * 0.5], top]);
  const leaf = (p: Pt, side: number, s: number) => {
    if (s > 0.05) hp.loop([p[0] + side * 3.3 * s, p[1] - 1.1 * s], 3.5 * s, 1.5 * s, side * -26, 8, 1.08);
  };
  leaf(at(0.4), -1, clamp(g - 0.35, 0, 1));
  leaf(at(0.42), 1, clamp(g - 0.7, 0, 1));
  leaf(at(0.7), -1, clamp(g - 1.6, 0, 1));
  leaf(at(0.72), 1, clamp(g - 2.1, 0, 1));
  const s = clamp((g - 2.6) / 1.4, 0, 1);
  if (s > 0.05) acc.loop([top[0] + 0.6 * s, top[1] - 3 * s], 2.3 * s, 3.8 * s, 14, 8, 1.08);
  return { home: hp.d, homeAcc: acc.d || 'M0 0' };
}

// a small bird: arrives from the page side, sits on his head, leaves
const qbez = (a: Pt, c: Pt, b: Pt, k: number): Pt => [
  (1 - k) * (1 - k) * a[0] + 2 * (1 - k) * k * c[0] + k * k * b[0],
  (1 - k) * (1 - k) * a[1] + 2 * (1 - k) * k * c[1] + k * k * b[1],
];
function drawBird(pen: Pen, eye: Pen, perch: Pt, name: string, amt: number, t: number): void {
  let c = perch, f = 1, fly = false;
  if (name === 'oiseau-arrive') {
    const e = 1 - (1 - amt) * (1 - amt);
    c = qbez([84, -128], [34, -156], perch, e);
    f = -1;
    fly = amt < 0.96;
  } else if (name === 'oiseau-part') {
    c = qbez(perch, [34, -112], [104, -172], amt * amt);
    fly = amt > 0.02;
  } else if (Math.floor(t / 1900) % 3 === 0) c = [c[0], c[1] - Math.max(0, Math.sin(t / 150)) * 1.6];
  const flap = fly ? Math.sin(t / 45) : 0;
  pen.loop(c, 3.4, 2.3, 0, 8, 1.08);
  pen.loop([c[0] + 3.3 * f, c[1] - 2.3], 1.8, 1.8, 0, 7, 1.08);
  pen.line([[c[0] + 4.9 * f, c[1] - 2.8], [c[0] + 7.2 * f, c[1] - 2.2], [c[0] + 4.9 * f, c[1] - 1.5]]);
  pen.line([[c[0] - 3 * f, c[1] - 0.6], [c[0] - 6.6 * f, c[1] - 2.8]]);
  pen.curve([[c[0] - 1.8 * f, c[1] - 1.2], [c[0] - 0.4 * f, c[1] - 3.8 - 3.8 * flap], [c[0] + 1.6 * f, c[1] - 1.4]]);
  if (!fly) {
    pen.line([[c[0] - 0.6, c[1] + 2.2], [c[0] - 0.8, c[1] + 3.8]]);
    pen.line([[c[0] + 1, c[1] + 2.2], [c[0] + 1.2, c[1] + 3.8]]);
  }
  eye.dot([c[0] + 3.9 * f, c[1] - 2.7], 0.45, 0.55);
}

type Pens = Record<'body' | 'feet' | 'hands' | 'head' | 'face' | 'dots' | 'lead' | 'back' | 'front' | 'fs' | 'bs' | 'accB' | 'accF' | 'fx' | 'critter', Pen>;
type H = (o: Pt) => Pt;

function drawFace(pens: Pens, H: H, f: string, look: number, lookY: number, t: number, still: boolean, faceK: number): void {
  const fc = pens.face, dt = pens.dots;
  const fx = (2.4 + look * 2.1) * faceK, fy = lookY * 1.7;
  const eL: Pt = [fx - 3.5, -1.6 + fy], eR: Pt = [fx + 3.1, -1.6 + fy];
  const blink = !still && (t % 4100 < 130 || (t % 9700 > 300 && t % 9700 < 420));
  const eyes = (rx: number, ry: number) => {
    dt.dot(H(eL), rx, ry);
    dt.dot(H(eR), rx, ry);
  };
  const arcEye = (e: Pt, upw: boolean) => fc.curve([H([e[0] - 1.6, e[1]]), H([e[0], e[1] + (upw ? -1.4 : 1.3)]), H([e[0] + 1.6, e[1]])]);
  const brow = (e: Pt, dy: number, tilt: number) => fc.line([H([e[0] - 1.6, e[1] - 3.6 + dy + tilt]), H([e[0] + 1.6, e[1] - 3.6 + dy - tilt])]);
  const m: Pt = [fx - 0.3, 4.6 + fy * 0.45];
  if (f === 'sleep' || f === 'yawn' || f === 'proud') {
    arcEye(eL, f === 'proud');
    arcEye(eR, f === 'proud');
  } else if (blink && f !== 'panic') {
    fc.line([H([eL[0] - 1.4, eL[1]]), H([eL[0] + 1.4, eL[1]])]);
    fc.line([H([eR[0] - 1.4, eR[1]]), H([eR[0] + 1.4, eR[1]])]);
  } else if (f === 'panic') {
    fc.loop(H(eL), 2.1, 2.3, 0, 7, 1.1);
    fc.loop(H(eR), 2.1, 2.3, 0, 7, 1.1);
    dt.dot(H(eL), 0.75, 0.75);
    dt.dot(H(eR), 0.75, 0.75);
  } else if (f === 'squint') {
    arcEye(eL, false);
    dt.dot(H(eR), 1.3, 1.75);
  } else if (f === 'focus') eyes(1.25, 1.05);
  else if (f === 'o') eyes(1.5, 2.1);
  else if (f === 'side') {
    dt.dot(H([eL[0] + 0.9, eL[1]]), 1.25, 1.6);
    dt.dot(H([eR[0] + 0.9, eR[1]]), 1.25, 1.6);
  } else eyes(1.3, 1.75);
  if (f === 'o' || f === 'panic') {
    brow(eL, -1.3, 0.4);
    brow(eR, -1.3, -0.4);
  } else if (f === 'focus') {
    brow(eL, 0.1, -0.25);
    brow(eR, 0.1, 0.25);
  } else if (f === 'side' || f === 'confused') {
    brow(eL, 0.6, 0);
    brow(eR, -1.4, -0.3);
  }
  const smile = () => fc.curve([H([m[0] - 3.4, m[1] - 0.8]), H([m[0], m[1] + 2.8]), H([m[0] + 3.4, m[1] - 1])]);
  switch (f) {
    case 'smile':
    case 'proud': smile(); break;
    case 'grin': dt.d += 'M' + P(H([m[0] - 3.8, m[1] - 1.2])) + 'Q' + P(H([m[0], m[1] + 6.4])) + ' ' + P(H([m[0] + 3.9, m[1] - 1.3])) + 'Z'; break;
    case 'o': fc.loop(H([m[0], m[1] + 0.6]), 1.3, 1.7, 0, 7, 1.1); break;
    case 'yawn': fc.loop(H([m[0], m[1] + 0.8]), 2, 2.8, 0, 8, 1.1); break;
    case 'flat': fc.line([H([m[0] - 2, m[1] + 0.4]), H([m[0] + 2, m[1] + 0.2])]); break;
    case 'side': fc.line([H([m[0] - 2, m[1] + 0.8]), H([m[0] + 2.2, m[1] - 0.3])]); break;
    case 'panic': fc.line([H([m[0] - 3, m[1] + 0.6]), H([m[0] - 1.5, m[1] - 0.6]), H([m[0], m[1] + 0.6]), H([m[0] + 1.5, m[1] - 0.6]), H([m[0] + 3, m[1] + 0.6])]); break;
    case 'confused': fc.line([H([m[0] - 2.4, m[1] + 0.6]), H([m[0] - 0.8, m[1] - 0.2]), H([m[0] + 0.8, m[1] + 0.6]), H([m[0] + 2.4, m[1] - 0.2])]); break;
    case 'focus':
      fc.line([H([m[0] - 1.8, m[1] + 0.4]), H([m[0] + 1.6, m[1] + 0.3])]);
      fc.loop(H([m[0] + 2.2, m[1] + 1.2]), 0.9, 1, 20, 6, 1.05);
      break;
    case 'sleep': fc.loop(H([m[0], m[1] + 0.8]), 0.9, 1.1, 0, 6, 1.05); break;
    case 'talk':
      if (Math.floor(t / 140) % 3 === 0) fc.line([H([m[0] - 2, m[1] + 0.4]), H([m[0] + 2, m[1] + 0.3])]);
      else dt.dot(H([m[0], m[1] + 0.8]), 1.6, still ? 1.6 : 1.1 + (Math.floor(t / 140) % 2) * 0.9);
      break;
    case 'squint': fc.line([H([m[0] - 2, m[1] + 0.6]), H([m[0] + 2.2, m[1] - 0.2])]); break;
    default: fc.curve([H([m[0] - 2.2, m[1]]), H([m[0], m[1] + 1.4]), H([m[0] + 2.2, m[1] - 0.2])]);
  }
}

interface PropCtx { x0: number; t: number; ph: number; amt: number; amtRaw: number; pose: string; body: boolean; ha: number }

function drawProp(name: string, pens: Pens, J: Joints, H: H, o: PropCtx): void {
  const F = pens.front, B = pens.back, x = o.x0, t = o.t;
  switch (name) {
    case 'book': {
      const M = add(mid(J.hB, J.hF), [0, -1]);
      F.poly(tf([[-10, -2], [0, 0], [0, -11], [-10, -13]], M, -6));
      F.poly(tf([[0, 0], [10, -2], [10, -13], [0, -11]], M, -6));
      for (const l of [[[-8, -9.4], [-2, -8.4]], [[-8, -6.4], [-2, -5.4]], [[2, -8.4], [8, -9.4]], [[2, -5.4], [8, -6.4]]] as Pt[][]) F.line(tf(l, M, -6));
      break;
    }
    case 'cup': {
      const ang = o.pose === 'drink' ? -32 : 0;
      const M = J.hF;
      F.poly(tf([[1.5, -8], [8.5, -8], [8, 0], [2, 0]], M, ang));
      F.loop(tf([[0.6, -4.2]], M, ang)[0], 2, 2.6, ang, 7, 1.1);
      if (!o.body) break;
      const w = Math.sin(t / 220) * 1.2;
      pens.fx.curve(tf([[4, -10], [3 + w, -13], [4.5, -16]], M, ang));
      pens.fx.curve(tf([[6.5, -10], [7.5 - w, -12.8], [6.5, -15.5]], M, ang));
      break;
    }
    case 'notepad': {
      const M = J.hB;
      F.poly(tf([[-4.5, -6], [4.5, -6], [4.5, 5], [-4.5, 5]], M, -12));
      for (const yy of [-3, 0, 2.6]) F.line(tf([[-2.6, yy], [2.8, yy]], M, -12));
      break;
    }
    case 'map': {
      const a = J.hB, b = J.hF;
      const x1 = Math.min(a[0], b[0]) - 2, x2 = Math.max(a[0], b[0]) + 2, y1 = a[1] - 10, y2 = a[1] + 5;
      F.poly([[x1, y1], [x2, y1 + 1], [x2, y2], [x1, y2 - 0.5]]);
      F.line([[x1 + (x2 - x1) / 3, y1 + 0.3], [x1 + (x2 - x1) / 3, y2 - 0.3]]);
      F.line([[x1 + (2 * (x2 - x1)) / 3, y1 + 0.6], [x1 + (2 * (x2 - x1)) / 3, y2 - 0.2]]);
      pens.fx.line([[x1 + 3, y2 - 4], [x1 + 7, y1 + 6], [x2 - 6, y2 - 5]]);
      pens.fx.line([[x2 - 5, y1 + 3], [x2 - 2, y1 + 6]]);
      pens.fx.line([[x2 - 2, y1 + 3], [x2 - 5, y1 + 6]]);
      break;
    }
    case 'telescope': {
      const eye = H([5.8, -1.6]);
      const ang = o.ha - 16 + Math.sin(o.ph * TAU) * 6;
      F.poly(tf([[1, -2.2], [26, -3.6], [26, 3.6], [1, 2.2]], eye, ang));
      F.line(tf([[9, -2.7], [9, 2.7]], eye, ang));
      F.line(tf([[18, -3.2], [18, 3.2]], eye, ang));
      break;
    }
    case 'umbrella': {
      const h = J.hF, T: Pt = [h[0] - 5, h[1] - 40];
      F.line([add(h, [0, 3]), T]);
      F.curve([add(h, [0, 3]), add(h, [-0.5, 6.5]), add(h, [-3.6, 5.8])]);
      const top: Pt[] = [[T[0] - 21, T[1] + 13], [T[0] - 15, T[1] + 2], [T[0] - 6, T[1] - 2.4], [T[0], T[1] - 2.8], [T[0] + 6, T[1] - 2.4], [T[0] + 15, T[1] + 2], [T[0] + 21, T[1] + 13]];
      const bot: Pt[] = [[T[0] + 14, T[1] + 9.6], [T[0] + 7, T[1] + 13.2], [T[0], T[1] + 9.4], [T[0] - 7, T[1] + 13.2], [T[0] - 14, T[1] + 9.6]];
      F.line(top.concat(bot).concat([top[0]]));
      F.line([[T[0], T[1] - 2.8], [T[0], T[1] + 9.4]]);
      if (!o.body) break;
      for (let i = 0; i < 9; i++) {
        const rx = -44 + i * 11 + ((t / 30 + i * 37) % 7);
        const ry = ((t * 0.17 + i * 53) % 140) - 150;
        if (Math.abs(rx - T[0]) < 23 && ry > T[1] - 6) continue;
        pens.fx.line([[rx, ry], [rx - 2, ry + 7]]);
      }
      break;
    }
    case 'rope': {
      const h = J.hF, a = o.ph * TAU;
      const Lc = add(h, [8 * Math.cos(a), -11 + 3 * Math.sin(a)]);
      F.curve([h, add(mid(h, Lc), [-2, -1]), add(Lc, [-8, 1])]);
      F.loop(Lc, 9, 3.4, 15 * Math.cos(a), 9, 1.08);
      break;
    }
    case 'rope-thrown': {
      const h = J.hF;
      F.curve([h, [h[0] + 22, h[1] - 6], [h[0] + 40, -6], [52, -1.5]]);
      F.loop([61, -1.8], 9, 2.6, 0, 9, 1.08);
      break;
    }
    case 'plane': {
      const M = add(J.hF, [2, -3]);
      F.poly(tf([[11, 0], [-7, -4.6], [-4, 0.4], [-7, 3.6]], M, -8));
      F.line(tf([[11, 0], [-4, 0.4]], M, -8));
      break;
    }
    case 'plane-fly': {
      const a = o.amt;
      const M: Pt = [J.hF[0] + 2 + 320 * a, J.hF[1] - 3 - 70 * a - 26 * Math.sin(a * Math.PI)];
      const ang = -12 - 12 * Math.sin(a * Math.PI * 3);
      F.poly(tf([[11, 0], [-7, -4.6], [-4, 0.4], [-7, 3.6]], M, ang));
      F.line(tf([[11, 0], [-4, 0.4]], M, ang));
      if (a > 0.05) pens.fx.line([add(M, [-12, 1]), add(M, [-22, 3])]);
      break;
    }
    case 'cursor': {
      const over = o.pose === 'carry' || o.pose === 'run' || o.pose === 'walk';
      const O: Pt = over ? add(J.hc, [-8.5, -45]) : [17, -64];
      const pts = tf([[0, 0], [0, 17], [4.2, 13.2], [7.1, 19.6], [9.7, 18.5], [6.9, 12.2], [12.4, 12.2]], O, over ? 0 : -6, over ? 1.5 : 1.15);
      pens.accF.poly(pts);
      F.poly(pts);
      break;
    }
    case 'ladder': {
      B.line([[x - 8, 0], [x - 8.5, -78]]);
      B.line([[x + 8, 0], [x + 8.4, -78]]);
      for (let i = 1; i <= 7; i++) B.line([[x - 8, -i * 9.8], [x + 8.2, -i * 9.8 + 0.4]]);
      break;
    }
    case 'door':
    case 'dooropen': {
      const open = name === 'dooropen';
      if (open) pens.bs.d += 'M' + P([x - 11, -0.5]) + 'L' + P([x + 11, -0.5]) + 'L' + P([x + 11, -49]) + 'L' + P([x - 11, -49]) + 'Z';
      B.line([[x - 12, 0], [x - 12, -50], [x + 12, -50], [x + 12, 0]]);
      if (open) {
        B.poly([[x - 12, 0], [x - 12, -50], [x - 23, -46.5], [x - 23, 3]]);
        B.loop([x - 20.5, -23], 1, 1, 0, 6, 1.1);
      } else {
        B.poly([[x - 10.5, 0], [x - 10.5, -48.5], [x + 10.5, -48.5], [x + 10.5, 0]]);
        B.loop([x + 6.5, -24], 1.1, 1.1, 0, 6, 1.1);
        B.line([[x - 7, -44], [x + 7, -44], [x + 7, -30], [x - 7, -30], [x - 7, -44]]);
      }
      break;
    }
    case 'hammock': {
      B.line([[x - 34, 0], [x - 34, -31]]);
      B.line([[x + 34, 0], [x + 34, -31]]);
      B.line([[x - 34, -29], [x - 27, -23]]);
      B.line([[x + 34, -29], [x + 27, -23]]);
      B.curve([[x - 27, -23], [x - 10, -9], [x + 10, -9], [x + 27, -23]]);
      B.curve([[x - 27, -23], [x - 9, -13], [x + 9, -13], [x + 27, -23]]);
      for (const k of [-18, -6, 6, 18]) B.line([[x + k, -13.5 - Math.abs(k) * 0.18], [x + k + 1, -9.5 - Math.abs(k) * 0.3]]);
      break;
    }
    case 'hammock-broken': {
      B.line([[x - 34, 0], [x - 34, -31]]);
      B.line([[x + 34, 0], [x + 34, -31]]);
      B.curve([[x - 34, -29], [x - 31, -16], [x - 27, -4]]);
      B.curve([[x + 34, -29], [x + 32, -18], [x + 29, -6]]);
      break;
    }
    case 'mirror': {
      B.line([[x - 6, 0], [x + 6, 0]]);
      B.line([[x, 0], [x, -27]]);
      B.loop([x, -42], 9, 14, 0, 10, 1.1);
      B.line([[x - 4, -46], [x - 1, -50]]);
      B.line([[x - 4, -41], [x + 1, -47]]);
      break;
    }
    // ----- his corner: one object at a time, chosen by the part of the page -----
    case 'lanterne': {
      // the pole stands on the page side, the lamp leans over toward his rock (+x)
      const lit = o.amt;
      B.line([[x - 9, 0.2], [x - 9.4, -60]]);
      B.line([[x - 13.4, 0.3], [x - 4.6, 0]]);
      B.line([[x - 9.4, -58.4], [x + 1, -59]]);
      B.line([[x + 1, -59], [x + 1, -55.4]]);
      const L: Pt = [x + 1, -43.5];
      F.poly([[L[0] - 4.6, L[1] - 8], [L[0] + 4.6, L[1] - 8], [L[0] + 5.4, L[1] + 5], [L[0] - 5.4, L[1] + 5]]);
      F.poly([[L[0] - 6, L[1] - 7.8], [L[0], L[1] - 11.8], [L[0] + 6, L[1] - 7.8]]);
      F.line([[L[0] - 6.4, L[1] + 5.6], [L[0] + 6.4, L[1] + 5.6]]);
      if (lit > 0.03) {
        const fl = lit * (0.86 + 0.14 * Math.sin(t / 110));
        pens.accF.poly([[L[0], L[1] - 5.8 * fl], [L[0] + 2.3 * fl, L[1] + 0.4], [L[0], L[1] + 2.8], [L[0] - 2.3 * fl, L[1] + 0.4]]);
        if (lit > 0.5)
          for (let i = 0; i < 6; i++) {
            const a = (i * 60 + 30) * R, r0 = 9.4, r2 = 9.4 + 3.6 * lit;
            pens.fx.line([[L[0] + Math.cos(a) * r0, L[1] - 1.5 + Math.sin(a) * r0], [L[0] + Math.cos(a) * r2, L[1] - 1.5 + Math.sin(a) * r2]]);
          }
      } else F.line([[L[0], L[1] + 2.8], [L[0], L[1] - 1.2]]);
      break;
    }
    case 'boite': {
      const fl = o.amt;
      B.line([[x + 1, 0.2], [x + 1.4, -27]]);
      B.line([[x - 3.6, 0.3], [x + 5.6, 0]]);
      F.poly([[x - 10, -27], [x + 10, -27], [x + 10, -38.6], [x + 8.4, -42.4], [x + 4.4, -44.4], [x, -44.9], [x - 4.4, -44.4], [x - 8.4, -42.4], [x - 10, -38.6]]);
      F.line([[x + 6.4, -27.6], [x + 6.4, -41.8]]);
      F.loop([x + 8.2, -33.5], 0.9, 0.9, 0, 6, 1.1);
      const pv: Pt = [x - 3, -31.5];
      const th = (180 - 90 * fl) * R;
      const u: Pt = [Math.cos(th), -Math.sin(th)];
      const tip: Pt = [pv[0] + u[0] * 11, pv[1] + u[1] * 11];
      F.line([pv, tip]);
      const nr: Pt = [-u[1], u[0]];
      const q1: Pt = [tip[0] - u[0] * 4.8, tip[1] - u[1] * 4.8];
      const flag: Pt[] = [tip, q1, [q1[0] + nr[0] * 3.8, q1[1] + nr[1] * 3.8], [tip[0] + nr[0] * 3.8, tip[1] + nr[1] * 3.8]];
      if (fl > 0.5) pens.accF.poly(flag);
      else F.poly(flag);
      break;
    }
    case 'chevalet-portrait':
    case 'chevalet-lignes':
    case 'chevalet-play': {
      B.line([[x - 9.5, 0.2], [x - 1.4, -47]]);
      B.line([[x + 9.5, 0], [x + 1.4, -47.2]]);
      B.line([[x + 0.4, 0.4], [x, -30]]);
      F.line([[x - 9, -17.2], [x + 9, -17.4]]);
      F.poly([[x - 12, -18], [x + 12.2, -18.2], [x + 12.6, -41.6], [x - 12.2, -42]]);
      const kind = name.slice(9);
      if (kind === 'portrait') {
        F.loop([x, -32.6], 4.4, 4.2, 0, 9, 1.1);
        F.curve([[x - 7.4, -18.6], [x, -26.4], [x + 7.4, -18.6]]);
        for (const a of [-112, -97, -82]) F.line([[x + Math.cos(a * R) * 4.2, -32.6 + Math.sin(a * R) * 4.2], [x + Math.cos((a - 8) * R) * 6.6, -32.6 + Math.sin((a - 8) * R) * 6.6]]);
        pens.fs.dot([x - 1.4, -33], 0.6, 0.8);
        pens.fs.dot([x + 1.8, -33], 0.6, 0.8);
      } else if (kind === 'lignes') {
        F.line([[x - 8.6, -37.6], [x + 5, -37.8]]);
        F.line([[x - 8.6, -33.2], [x + 8, -33.3]]);
        F.line([[x - 8.6, -28.8], [x + 2.6, -28.9]]);
        F.line([[x + 3.2, -23.8], [x + 5.4, -21.4], [x + 9.4, -26.4]]);
      } else {
        F.poly([[x - 2.8, -35.4], [x - 2.8, -24.8], [x + 5.8, -30.1]]);
        F.line([[x - 9, -21.4], [x + 9, -21.5]]);
        pens.fs.dot([x - 2, -21.4], 1, 1);
      }
      break;
    }
    case 'pied': {
      B.line([[x - 7, 0.4], [x - 0.3, -5.2]]);
      B.line([[x + 7, 0.2], [x + 0.3, -5.2]]);
      B.line([[x, -5], [x + 0.4, -45]]);
      B.line([[x + 0.4, -45], [x + 6.6, -50.6]]);
      pens.fs.dot([x + 8, -52.4], 2.8, 3.3);
      break;
    }
    case 'porte': {
      const op = o.amt;
      if (op > 0.02) pens.bs.d += 'M' + P([x - 11, -0.5]) + 'L' + P([x + 11, -0.5]) + 'L' + P([x + 11, -49]) + 'L' + P([x - 11, -49]) + 'Z';
      B.line([[x - 12, 0], [x - 12, -50]]);
      B.line([[x - 12, -50], [x + 12, -50]]);
      B.line([[x + 12, -50], [x + 12, 0]]);
      const fe = x + 11 - 34 * op, skw = 3.6 * op;
      F.poly([[x - 11, 0], [x - 11, -48.6], [fe, -48.6 + skw], [fe, skw * 0.9]]);
      F.loop([fe + (op < 0.5 ? -4.6 : 3), -24], 1.1, 1.1, 0, 6, 1.1);
      if (op < 0.3) F.line([[x - 7, -44], [x + 7, -44], [x + 7, -30], [x - 7, -30], [x - 7, -44]]);
      break;
    }
    case 'panneau': {
      const sp = (o.amtRaw || 0) * 720 * R;
      B.line([[x, 0.4], [x + 0.4, -57]]);
      const board = (y: number, s: number, len: number) => {
        const e = x + len * s, t0 = x + (len - 4.6) * s;
        F.poly([[x, y - 3.4], [t0, y - 3.4], [e, y], [t0, y + 3.4], [x, y + 3.4]]);
        if (Math.abs(s) > 0.4) F.line([[x + 2.6 * s, y - 0.2], [x + (len - 8) * s, y]]);
      };
      const s1 = Math.cos(sp), s2 = Math.cos(sp * 1.25 + Math.PI);
      if (Math.abs(s1) > 0.08) board(-49, s1, 17);
      if (Math.abs(s2) > 0.08) board(-39, s2, 15);
      break;
    }
    case 'livres': {
      F.poly([[x - 13, 0], [x + 11, 0], [x + 11.4, -6.4], [x - 12.6, -6.6]]);
      F.line([[x - 11.5, -2.2], [x + 8.5, -2.3]]);
      F.poly([[x - 10, -6.6], [x + 9, -6.4], [x + 8.6, -12.8], [x - 10.4, -13]]);
      F.line([[x - 7.6, -6.8], [x - 7.8, -12.8]]);
      F.poly([[x - 11.6, -13], [x + 6.4, -12.6], [x + 5.6, -18.6], [x - 12.2, -19]]);
      F.line([[x - 9.4, -15.8], [x + 3.4, -15.6]]);
      break;
    }
    // ----- small things he holds -----
    case 'arrosoir': {
      const ang = o.pose === 'water' ? 30 : 0;
      const M = J.hF;
      F.poly(tf([[-3, 1.6], [7, 1.6], [7.6, 10.6], [-3.6, 10.6]], M, ang));
      F.line(tf([[7, 4.6], [15.4, -0.4]], M, ang));
      F.line(tf([[14.2, -1.8], [16.8, 1]], M, ang));
      F.curve(tf([[-2.6, 1.6], [2, -3.8], [6.4, 1.6]], M, ang));
      if (o.pose === 'water' && o.body) {
        const tip = tf([[16, -0.2]], M, ang)[0];
        for (let i = 0; i < 4; i++) {
          const k = (t / 380 + i / 4) % 1;
          const p: Pt = [tip[0] + 1.4 + i * 0.7 + k * 2, tip[1] + 2 + k * (-tip[1] - 3)];
          pens.fx.line([p, [p[0] + 0.3, p[1] + 2.4]]);
        }
      }
      break;
    }
    case 'lettre': {
      const a = J.hB, b = J.hF;
      const cx = (a[0] + b[0]) / 2, cy = Math.min(a[1], b[1]) - 4;
      F.poly([[cx - 5.6, cy - 8], [cx + 5.6, cy - 8.4], [cx + 5.8, cy + 5], [cx - 5.4, cy + 5.2]]);
      for (const yy of [-5, -2.2, 0.6]) F.line([[cx - 3.6, cy + yy], [cx + 3.6, cy + yy - 0.1]]);
      break;
    }
    case 'enveloppe': {
      const M = add(J.hF, [1.5, -1]);
      F.poly(tf([[-1, -3.4], [10, -3.4], [10, 3.6], [-1, 3.6]], M, -8));
      F.line(tf([[-1, -3.4], [4.5, 0.8], [10, -3.4]], M, -8));
      break;
    }
    default:
      break;
  }
}

function drawFx(pose: string, fx: Pen, J: Joints): void {
  if (pose === 'run') {
    for (let i = 0; i < 3; i++) fx.line([[J.hip[0] - 14 - i * 2, J.hip[1] - 12 + i * 8], [J.hip[0] - 24 - i * 3, J.hip[1] - 12 + i * 8]]);
  } else if (pose === 'jump') {
    fx.line([[J.fB[0] - 3, J.fB[1] + 5], [J.fB[0] - 5, J.fB[1] + 10]]);
    fx.line([[J.fF[0] + 3, J.fF[1] + 5], [J.fF[0] + 5, J.fF[1] + 10]]);
  } else if (pose === 'trip') {
    fx.line([[J.hc[0] - 16, J.hc[1] - 6], [J.hc[0] - 22, J.hc[1] - 9]]);
    fx.line([[J.hc[0] - 14, J.hc[1] - 13], [J.hc[0] - 19, J.hc[1] - 18]]);
  } else if (pose === 'lasso') {
    fx.curve([add(J.hF, [-14, -14]), add(J.hF, [0, -20]), add(J.hF, [14, -14])]);
  } else if (pose === 'scratch') {
    fx.line([add(J.hc, [-8, -15]), add(J.hc, [-11, -19])]);
    fx.line([add(J.hc, [-3, -17]), add(J.hc, [-4, -22])]);
  } else if (pose === 'erase' || pose === 'erasefoot') {
    const h = J.hF;
    fx.line([add(h, [6, 4]), add(h, [9, 6])]);
    fx.line([add(h, [8, 1]), add(h, [11, 2])]);
  }
}

/** What the engine asks for, at one moment. */
export interface Look {
  pose: string;
  face: string;
  prop: string;
  look: number;
  lookY: number;
  dir: number;
  lift: number;
  gag: string;
  bubble: string;
  amount: number;
  anchor: number;
  body: boolean;
  still: boolean;
  snap?: boolean;
}

/** The paths of one frame. back and front are drawn stroke by stroke; backFill and frontFill fill them. */
export type PathKey = 'bs' | 'backFill' | 'back' | 'accB' | 'body' | 'feet' | 'head' | 'face' | 'dots' | 'hands' | 'frontFill' | 'front' | 'fs' | 'critter' | 'accF' | 'lead' | 'fx';
export interface Frame {
  flip: string;
  clip: boolean;
  d: Record<PathKey, string>;
  fillOp: number;
  solidOp: number;
  accOp: number;
  bubble: string;
  bx: number;
  by: number;
}

/** One drawing (Mino, or the object of his corner): it remembers what it drew, to glide from one pose to the next. */
export class Rig {
  private lastProp: string | null = null;
  private p0 = 0;
  private tDir = 0;
  private tAt = -1e9;
  private bPose = '';
  private bFrom: { sk: Skel; pose: string } | null = null;
  private bDur = 1;
  private bAt = 0;
  private lastSk: Skel | null = null;
  private penOn: boolean | null = null;
  private penAt = -1e9;
  private penPose = '';

  draw(pr: Look, time: number): Frame {
    const still = pr.still;
    const t = still ? 0 : time;
    const pose = pr.pose || 'stand';
    const propRaw = pr.prop || '';
    if (propRaw !== this.lastProp) {
      this.lastProp = propRaw;
      this.p0 = pr.snap ? t - 99999 : t;
    }
    const undraw = propRaw.charAt(0) === '-';
    const prop = undraw ? propRaw.slice(1) : propRaw;
    const prog = still ? 1 : clamp((t - this.p0) / (BIG[prop] ? 1300 : ENVP[prop] ? 1200 : 850), 0, 1);
    const reveal = undraw ? 1 - prog : prog;
    const dir = pr.dir === -1 ? -1 : 1;
    // turning round (280 ms): halfway he faces us, face centred and body a little narrower, then he faces the other way
    let side = dir, faceK = 1;
    if (!still) {
      if (!this.tDir) this.tDir = dir;
      if (dir !== this.tDir) {
        const k0 = clamp((t - this.tAt) / 280, 0, 1);
        this.tAt = k0 < 1 ? t - 280 * (1 - k0) : t;
        this.tDir = dir;
      }
      const k = clamp((t - this.tAt) / 280, 0, 1);
      if (k < 1) {
        side = k < 0.5 ? -dir : dir;
        faceK = Math.abs(1 - 2 * k);
      }
    }
    const sx = side * (0.84 + 0.16 * faceK);
    const per = PER[pose] || 2400;
    const ph = still ? 0.3 : (t % per) / per;
    const seed = still ? 0 : Math.floor(t / 125) % 3;
    const br = still ? 0 : pose === 'sleep' ? Math.sin(t / 1100) * 1.6 : Math.sin(t / 650);
    const look = clamp(pr.look, -1, 1);
    const lookY = clamp(pr.lookY, -1, 1);
    const lift = pr.lift || 0;
    const gag = pr.gag || '';
    const anchor = pr.anchor;
    const amtRaw = pr.amount || 0;
    const amt = clamp(amtRaw, 0, 1);
    const showBody = pr.body;
    const cfg = minoPose(pose, ph, br, anchor, prop);
    const pens: Pens = {
      body: new Pen(seed, 0.55), feet: new Pen(seed + 1, 0.3), hands: new Pen(seed + 6, 0.3), head: new Pen(seed + 3, 0.5), face: new Pen(seed + 5, 0.3),
      dots: new Pen(seed, 0), lead: new Pen(seed, 0), back: new Pen(seed + 7, 0.5), front: new Pen(seed + 9, 0.5), fs: new Pen(seed, 0), bs: new Pen(seed, 0),
      accB: new Pen(seed, 0.2), accF: new Pen(seed + 2, 0.25), fx: new Pen(seed + 4, 0.4), critter: new Pen(seed + 8, 0.25),
    };
    let sk = skeleton(cfg, pose, lift);
    // smooth transitions: the body glides from the last drawn frame to the new pose
    let fromPeek = false;
    if (!still) {
      if (pose !== this.bPose) {
        if (this.lastSk) this.bFrom = { sk: this.lastSk, pose: this.bPose };
        this.bDur = blendDur(this.bPose, pose);
        this.bPose = pose;
        this.bAt = t;
      }
      if (this.bFrom) {
        const k = clamp((t - this.bAt) / this.bDur, 0, 1);
        if (k >= 1) this.bFrom = null;
        else {
          sk = mixSkel(this.bFrom.sk, sk, k * k * (3 - 2 * k));
          fromPeek = this.bFrom.pose === 'peek';
        }
      }
      this.lastSk = sk;
    }
    const J = sk.J;
    const ha = sk.ha;
    const H = (o: Pt): Pt => {
      const q = rot(o, ha, [0, 0]);
      return [J.hc[0] + q[0], J.hc[1] + q[1]];
    };
    if (showBody) {
      const b = pens.body;
      b.line([J.sho, J.eB, J.hB]);
      b.line([J.hip, J.kB, J.fB]);
      b.line([J.hip, J.neck]);
      b.line([J.hip, J.kF, J.fF]);
      b.line([J.sho, J.eF, J.hF]);
      mitten(pens.hands, J.eB, J.hB);
      mitten(pens.hands, J.eF, J.hF);
      const footAng = sk.fa;
      pens.feet.loop(add(J.fB, rot([1.9, -0.8], footAng, [0, 0])), 4, 2.2, footAng, 8, 1.08);
      if (gag !== 'nofoot') {
        const bf = gag === 'bigfoot';
        pens.feet.loop(add(J.fF, rot([bf ? 3.8 : 1.9, bf ? -1.9 : -0.8], footAng, [0, 0])), bf ? 6.8 : 4, bf ? 3.4 : 2.2, footAng, 8, 1.08);
      }
      pens.head.loop(J.hc, 11.6, 11.1, ha + 200, 11, 1.13);
      // hair tuft
      for (const a0 of [-116, -101, -86]) {
        const a = a0 + 11 * (1 - faceK);
        const base = H([Math.cos(a * R) * 11, Math.sin(a * R) * 11]);
        const tip = H([Math.cos((a - 9 * faceK) * R) * 16, Math.sin((a - 9 * faceK) * R) * 16]);
        pens.face.curve([base, H([Math.cos((a - 2) * R) * 14, Math.sin((a - 2) * R) * 14 - 0.6]), tip]);
      }
      drawFace(pens, H, pr.face || 'calm', look, lookY, t, still, faceK);
      // the pencil only exists in his hand: it grows out of his fist when he starts drawing and shrinks back after
      const inHand = !!PENCIL[pose];
      if (!still) {
        if (this.penOn === null) {
          this.penOn = inHand;
          this.penAt = -1e9;
        }
        if (inHand !== this.penOn) {
          this.penOn = inHand;
          this.penAt = t;
        }
        if (inHand) this.penPose = pose;
      }
      const pk = still ? 1 : clamp((t - this.penAt) / 200, 0, 1);
      const penS = inHand ? pk : 1 - pk;
      if (penS > 0.3) {
        const pp = inHand ? pose : this.penPose || 'draw';
        const tipFirst = pp === 'erase' || pp === 'erasefoot';
        const dirv: Pt = pp === 'write' ? [0.5, 0.86] : pp === 'erasefoot' || pp === 'drawfoot' ? [0.4, 0.92] : [0.82, 0.57];
        const hc2 = add(J.hF, [dirv[0] * 2.4, dirv[1] * 2.4]);
        const a0: Pt = [hc2[0] - dirv[0] * 7 * penS, hc2[1] - dirv[1] * 7 * penS];
        const a1: Pt = [hc2[0] + dirv[0] * 8 * penS, hc2[1] + dirv[1] * 8 * penS];
        const pa = tipFirst ? a1 : a0, pb = tipFirst ? a0 : a1;
        pens.accF.poly(pencil(pa, pb, 2.6));
        pens.lead.poly(lead(pa, pb, 2.6));
      }
      if (gag === 'tie') {
        const nk = J.neck;
        const tl = Math.hypot(J.neck[0] - J.hip[0], J.neck[1] - J.hip[1]) || 1;
        const d: Pt = [(J.neck[0] - J.hip[0]) / tl, (J.neck[1] - J.hip[1]) / tl];
        const sd: Pt = [-d[1], d[0]];
        const at = (k: number, w: number): Pt => [nk[0] - d[0] * k + sd[0] * w, nk[1] - d[1] * k + sd[1] * w];
        pens.accF.poly([at(0.5, -1.6), at(0.5, 1.6), at(3, 0.9), at(3, -0.9)]);
        pens.accF.poly([at(3, -0.9), at(3, 0.9), at(11, 1.9), at(13.5, 0), at(11, -1.9)]);
      }
    }
    const fill4 = reveal * reveal * reveal * reveal;
    const fillOp = NOFILL[prop] ? 0 : fill4;
    const x0 = clamp(anchor, -300, 300);
    if (prop.indexOf('oiseau') === 0) {
      if (showBody) drawBird(pens.critter, pens.lead, H([0.4, -14.6]), prop, amt, t);
    } else if (prop) drawProp(prop, pens, J, H, { x0, t, ph, amt, amtRaw, pose, body: showBody, ha });
    drawFx(pose, pens.fx, J);
    const bubble = pr.bubble || '';
    const bob = bubble === 'Zzz' ? (t / 90) % 8 : bubble ? Math.abs(Math.sin(t / 160)) * 2 : 0;
    const z = (p: Pen) => p.d || 'M0 0';
    return {
      flip: 'scale(' + Math.round(sx * 1000) / 1000 + ' 1)',
      clip: pose === 'peek' || fromPeek,
      d: {
        bs: z(pens.bs), backFill: z(pens.back), back: trimD(pens.back.d, reveal), accB: z(pens.accB), body: z(pens.body), feet: z(pens.feet), head: z(pens.head),
        face: z(pens.face), dots: z(pens.dots), hands: z(pens.hands), frontFill: z(pens.front), front: trimD(pens.front.d, reveal), fs: z(pens.fs),
        critter: z(pens.critter), accF: z(pens.accF), lead: z(pens.lead), fx: z(pens.fx),
      },
      fillOp,
      solidOp: 0.9 * fill4,
      accOp: prop === 'cursor' ? fillOp : 1,
      bubble: showBody ? bubble : '',
      bx: r1(dir * (J.hc[0] + 10)),
      by: r1(J.hc[1] - 16 - bob),
    };
  }
}
