// The look of the CV (lot CV-2): 12 templates and their options. The same rules as the server
// (career CvDesign.java): a value the server would refuse falls back to the template's default here
// too, so the preview always shows what is saved.

export type TemplateId =
  | 'modern' | 'minimal' | 'corporate' | 'executive' | 'creative' | 'technical'
  | 'academic' | 'ats' | 'hospitality' | 'sales' | 'international' | 'european';
/** The three names before lot CV-2 are still read (each becomes the closest template). */
export type Template = TemplateId | 'original' | 'classique' | 'compact';
export type FontId = 'sans' | 'arial' | 'verdana' | 'trebuchet' | 'georgia' | 'times';
export type Size = 's' | 'm' | 'l';
export type Margins = 'narrow' | 'normal' | 'wide';
export type Spacing = 'tight' | 'normal' | 'airy';

export interface CvDesign {
  template: TemplateId; pages: 1 | 2; color: string; font: FontId; size: Size; margins: Margins; spacing: Spacing;
  columns: 1 | 2; icons: boolean; photo: boolean;
}

export interface TemplateInfo {
  v: TemplateId; label: string; text: string;
  /** Read well by recruiting software (ATS): one column, real text, usual section titles. */
  ats: boolean;
  color: string; font: FontId; columns: 1 | 2; icons: boolean;
}

export const TEMPLATES: TemplateInfo[] = [
  { v: 'modern', label: 'Moderne', text: 'Titres en couleur, une colonne. Clair et sobre.', ats: true, color: '#2f7053', font: 'sans', columns: 1, icons: false },
  { v: 'minimal', label: 'Minimal', text: 'Beaucoup de blanc, aucun trait. Le texte d’abord.', ats: true, color: '#374151', font: 'sans', columns: 1, icons: false },
  { v: 'corporate', label: 'Entreprise', text: 'Titres sur fond clair, trait sous le nom. Banque, industrie, conseil.', ats: true, color: '#1f4e79', font: 'arial', columns: 1, icons: false },
  { v: 'executive', label: 'Direction', text: 'Nom centré, police à empattement. Pour les postes à responsabilité.', ats: true, color: '#111111', font: 'georgia', columns: 1, icons: false },
  { v: 'creative', label: 'Créatif', text: 'Bandeau de couleur, deux colonnes. Design, communication, marketing.', ats: false, color: '#5b3a8c', font: 'sans', columns: 2, icons: true },
  { v: 'technical', label: 'Technique', text: 'Compétences à gauche, outils en police fixe. Informatique, ingénierie.', ats: false, color: '#0f5e66', font: 'sans', columns: 2, icons: false },
  { v: 'academic', label: 'Académique', text: 'Sobre et dense. Recherche, enseignement, doctorat.', ats: true, color: '#8b1e3f', font: 'times', columns: 1, icons: false },
  { v: 'ats', label: 'ATS', text: 'Le plus simple : une colonne, sans icône ni photo. Pour les grands groupes.', ats: true, color: '#111111', font: 'arial', columns: 1, icons: false },
  { v: 'hospitality', label: 'Hôtellerie et restauration', text: 'Chaleureux, titres en pastille, photo possible.', ats: false, color: '#a3460f', font: 'trebuchet', columns: 2, icons: true },
  { v: 'sales', label: 'Commerce et service client', text: 'Résultats en couleur, titres marqués. Vente, relation client.', ats: true, color: '#1d4ed8', font: 'arial', columns: 1, icons: false },
  { v: 'international', label: 'International', text: 'Coordonnées à droite, sans photo. Pour postuler à l’étranger.', ats: true, color: '#1f4e79', font: 'sans', columns: 1, icons: false },
  { v: 'european', label: 'Européen', text: 'Titres dans une colonne à gauche, comme le modèle européen.', ats: false, color: '#1f4e79', font: 'arial', columns: 1, icons: false },
];

const OLD_NAMES: Record<string, TemplateId> = { original: 'modern', classique: 'executive', compact: 'technical' };

/** Colours checked against white (5:1 at least). */
export const PALETTE: { v: string; label: string }[] = [
  { v: '#2f7053', label: 'Vert' }, { v: '#1f4e79', label: 'Bleu marine' }, { v: '#1d4ed8', label: 'Bleu' },
  { v: '#0f5e66', label: 'Pétrole' }, { v: '#8b1e3f', label: 'Bordeaux' }, { v: '#5b3a8c', label: 'Violet' },
  { v: '#a3460f', label: 'Terracotta' }, { v: '#7a4a1f', label: 'Brun' }, { v: '#374151', label: 'Anthracite' },
  { v: '#111111', label: 'Noir' },
];

/** Fonts already on the computer: nothing is downloaded, each has system fallbacks. */
export const FONTS: { v: FontId; label: string; css: string }[] = [
  { v: 'sans', label: 'Inter ou police système', css: "Inter, 'Segoe UI', Roboto, 'Helvetica Neue', Arial, sans-serif" },
  { v: 'arial', label: 'Arial', css: "Arial, 'Liberation Sans', Helvetica, sans-serif" },
  { v: 'verdana', label: 'Verdana', css: "Verdana, 'DejaVu Sans', Geneva, sans-serif" },
  { v: 'trebuchet', label: 'Trebuchet', css: "'Trebuchet MS', 'Segoe UI', 'DejaVu Sans', sans-serif" },
  { v: 'georgia', label: 'Georgia', css: "Georgia, 'DejaVu Serif', 'Times New Roman', serif" },
  { v: 'times', label: 'Times', css: "'Times New Roman', Times, 'Liberation Serif', serif" },
];

export const SIZES: { v: Size; label: string }[] = [{ v: 's', label: 'Petite' }, { v: 'm', label: 'Normale' }, { v: 'l', label: 'Grande' }];
export const MARGINS: { v: Margins; label: string }[] = [{ v: 'narrow', label: 'Étroites' }, { v: 'normal', label: 'Normales' }, { v: 'wide', label: 'Larges' }];
export const SPACINGS: { v: Spacing; label: string }[] = [{ v: 'tight', label: 'Serré' }, { v: 'normal', label: 'Normal' }, { v: 'airy', label: 'Aéré' }];

export const MIN_CONTRAST = 5;

export const templateInfo = (v: string | undefined): TemplateInfo =>
  TEMPLATES.find((t) => t.v === (OLD_NAMES[v ?? ''] ?? v)) ?? TEMPLATES[0];

export const fontCss = (v: FontId) => (FONTS.find((f) => f.v === v) ?? FONTS[0]).css;

const oneOf = <T extends string>(v: unknown, list: { v: T }[], fallback: T): T =>
  list.some((x) => x.v === v) ? (v as T) : fallback;

/** The design with every option known and valid, as the server keeps it. */
export function designOf(d: Partial<Record<keyof CvDesign, unknown>> | null | undefined): CvDesign {
  const src = d ?? {};
  const t = templateInfo(typeof src.template === 'string' ? src.template : '');
  const fallbackColor = src.template === 'compact' ? '#2f7053' : t.color;
  const plain = t.v === 'ats';
  return {
    template: t.v,
    pages: src.pages === 2 ? 2 : 1,
    color: typeof src.color === 'string' && /^#[0-9a-fA-F]{6}$/.test(src.color.trim()) ? readable(src.color.trim().toLowerCase()) : fallbackColor,
    font: oneOf(src.font, FONTS, t.font),
    size: oneOf(src.size, SIZES, 'm'),
    margins: oneOf(src.margins, MARGINS, 'normal'),
    spacing: oneOf(src.spacing, SPACINGS, 'normal'),
    columns: plain ? 1 : typeof src.columns === 'number' ? (src.columns === 2 ? 2 : 1) : t.columns,
    icons: !plain && (typeof src.icons === 'boolean' ? src.icons : t.icons),
    photo: !plain && src.photo === true,
  };
}

/** Another template with its own colour, font, columns and icons; the rest of the design stays. */
export function withTemplate(d: CvDesign, v: TemplateId): CvDesign {
  const t = templateInfo(v);
  return designOf({ ...d, template: v, color: t.color, font: t.font, columns: t.columns, icons: t.icons });
}

/** Whether recruiting software reads this design well, and why not. */
export function atsNotes(d: CvDesign): string[] {
  const notes: string[] = [];
  if (!templateInfo(d.template).ats) notes.push('ce modèle n’est pas fait pour les logiciels de recrutement');
  if (d.columns === 2) notes.push('deux colonnes');
  if (d.photo) notes.push('une photo');
  if (d.icons) notes.push('des icônes');
  return notes;
}

// ---------------------------------------------------------------- contrast (WCAG 2)

const channel = (c: number) => {
  const v = c / 255;
  return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
};
const rgb = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
const luminance = ([r, g, b]: number[]) => 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);

export const contrastWithWhite = (hex: string) => 1.05 / (luminance(rgb(hex)) + 0.05);

/** The colour, darkened by steps of 10 % until it reads on white (and carries white text). */
export function readable(hex: string): string {
  let [r, g, b] = rgb(hex);
  for (let i = 0; i < 40 && 1.05 / (luminance([r, g, b]) + 0.05) < MIN_CONTRAST; i++) {
    r = Math.round(r * 0.9);
    g = Math.round(g * 0.9);
    b = Math.round(b * 0.9);
  }
  return '#' + [r, g, b].map((x) => x.toString(16).padStart(2, '0')).join('');
}
