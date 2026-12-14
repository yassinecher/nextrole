// Layout checks only (ng serve on 4301): a fake signed-in user for /api/account/me, with the role
// from the « mockrole » cookie (candidate, coach, admin), and a fake onboarding interview. Every other
// call goes to the local cluster and answers 401, so the pages show their error states. No real
// account is used.
const THEMES = ['Ce que vous cherchez', 'Votre formation', 'Vos expériences', 'Vos projets', 'Vos compétences', 'Contrat et rythme'];
const INTERVIEW = {
  id: 'mock', language: 'fr', status: 'active', createdAt: '2026-11-25T10:00:00Z', finishedAt: null,
  themes: THEMES.map((label, n) => ({ n, label, state: n === 0 ? 'done' : n === 1 ? 'current' : 'todo' })),
  turns: [
    { id: 't1', n: 0, theme: 0, question: 'Quel poste cherchez-vous en ce moment, et dans quelle ville aimeriez-vous travailler ?',
      answer: 'Développeur full-stack, à Tunis ou en télétravail.', skipped: false, read: true,
      proposal: { profile: { target: 'Développeur full-stack', city: 'Tunis' }, workModes: ['remote'] }, proposalStatus: 'pending', answeredAt: '2026-11-25T10:01:00Z' },
    { id: 't2', n: 1, theme: 1, question: 'Parlez-moi de votre formation : quelle école, quel diplôme, et en quelle année ?',
      answer: null, skipped: false, read: false, proposal: null, proposalStatus: null, answeredAt: null },
  ],
  currentTurnId: 't2', complete: false, pending: 1, aiError: null,
};
const PROFILE = {
  doc: { target: '', alsoOpen: '', city: '', available: '', priorities: '', workModes: [], contracts: [], keywords: [],
    entries: [], skills: [], languages: [], links: [], quotes: [], checks: [] },
  completion: 10, onboardingDoneAt: null, updatedAt: null,
};

// Sample figures for the admin consumption and visitors pages (layout only).
const DAYS = Array.from({ length: 30 }, (_, i) => new Date(Date.UTC(2026, 10, 8 + i)).toISOString().slice(0, 10));
const LINE = (id, cost, ok, incomplete) => ({ id, at: '2026-12-06T10:0' + id + ':00Z', kind: 'chat', provider: 'NVIDIA', model: 'meta/llama-3.3-70b-instruct',
  feature: 'practice.feedback', ok, error: ok ? null : 'http_429', tokensIn: 1200, tokensOut: 300, tokensCached: 0, units: null, unit: null,
  costUsd: cost, costSource: cost == null ? null : 'price', incomplete, ms: 900, sessionId: '11111111-2222-3333-4444-555555555555', language: 'ar-TN' });
const G = (key, n, c) => ({ key, label: key, requests: n, failed: 1, incomplete: 0, costUsd: c, tokensIn: n * 1000, tokensOut: n * 300 });
const USAGE = {
  totals: { requests: 420, failed: 6, incomplete: 3, costUsd: 0.42, tokensIn: 400000, tokensOut: 120000, tokensCached: 5000, seconds: 1800, characters: 24000, users: 12 },
  days: DAYS.map((day, i) => ({ day, requests: 10 + i, failed: i % 7 === 0 ? 1 : 0, incomplete: 0, costUsd: (i % 5) * 0.01 })),
  byProvider: [G('NVIDIA', 300, 0), G('Azure Speech', 80, 0.3)], byModel: [G('meta/llama-3.3-70b-instruct', 300, 0)],
  byFeature: [G('practice.feedback', 200, 0.1), G('voice.transcribe', 80, 0)], byKind: [G('chat', 300, 0), G('tts', 80, 0.3)],
  interviews: { started: 14, completed: 9, abandoned: 3, open: 2, deleted: 0, failedRequests: 4, completedPartial: 1, costCompletedUsd: 0.27,
    averageCompletedUsd: 0.03, targetUsd: 0.02, overTarget: true, abandonAfterHours: 24 },
  topSessions: [{ sessionId: '11111111-2222-3333-4444-555555555555', type: 'practice', mode: 'oral', language: 'ar-TN', status: 'completed',
    startedAt: '2026-12-06T10:00:00Z', requests: 22, incomplete: 1, costUsd: 0.05 }],
  topOperations: [LINE(1, 0.004, true, null), LINE(2, null, false, 'no_usage')],
  monthSpentUsd: 0.12, monthlyBudgetUsd: 10, choices: { provider: ['NVIDIA', 'Azure Speech'], model: ['meta/llama-3.3-70b-instruct'], feature: ['practice.feedback'], language: ['fr', 'ar-TN'] },
};
const PRICES = [{ id: 'p1', provider: 'NVIDIA', model: 'meta/llama-3.3-70b-instruct', unit: 'token', inputPer1m: 0, outputPer1m: 0, cachedPer1m: null, unitPrice: null,
  validFrom: '2026-12-07T00:00:00Z', validTo: null, source: 'https://build.nvidia.com' }];
const LIMITS = [{ id: 'l1', scope: 'provider', provider: 'GitHub', metric: 'requests', value: 60, period: 'hour', source: 'https://docs.github.com/rest/rate-limit', note: null, used: 51 }];
const M = (key, limit, used, unit, resetsAt) => {
  const percent = limit == null ? 0 : limit === 0 ? 100 : Math.min(100, Math.round(used * 100 / limit));
  return { key, limit, used, left: limit == null ? null : Math.max(0, limit - used), unit, resetsAt, percent,
    warning: limit == null ? 0 : percent >= 100 ? 100 : percent >= 90 ? 90 : percent >= 75 ? 75 : 0 };
};
const USAGE_ME = { plan: { code: 'free', name: 'Gratuit' }, warning: 75, windows: [
  { key: 'day', percent: 78, resetsAt: '2026-12-08T00:00:00+01:00' }, { key: 'week', percent: 31, resetsAt: '2026-12-14T00:00:00+01:00' }] };
const L = (c, i, d, w, m, s, a, g, x, td, tw) => ({ chatPerDay: c, interviewsPerMonth: i, voiceMinutesDay: d, voiceMinutesWeek: w, voiceMinutesMonth: m,
  voiceSessionMinutes: s, cvAnalysesMonth: a, cvGenerationsMonth: g, matchesPerDay: x, tokensDay: td, tokensWeek: tw });
const P = (period, amountMinor) => ({ country: 'TN', currency: 'TND', period, amountMinor });
const PLANS = { billingEnabled: false, members: { free: 412 }, plans: [
  { code: 'free', name: 'Gratuit', tagline: 'Découvrir et essayer nextrole.', features: [], status: 'active', position: 0,
    limits: L(null, 2, null, null, null, 10, null, null, null, 100000, 300000), prices: [P('month', 0)], updatedAt: '2026-12-07T03:00:00Z' },
  { code: 'pro', name: 'Pro', tagline: 'Mieux réussir ses entretiens et chercher plus vite.', features: [], status: 'disabled', position: 1,
    limits: L(null, 6, null, null, null, 15, null, null, null, 400000, 1200000), prices: [P('month', 19900), P('quarter', 54000), P('year', 199000)], updatedAt: '2026-12-07T03:00:00Z' },
  { code: 'premium', name: 'Premium', tagline: 'Coaching IA intensif et préparation à l’international.', features: [], status: 'disabled', position: 2,
    limits: L(null, 15, null, null, null, 20, null, null, null, 1000000, 3000000), prices: [P('month', 39900), P('quarter', 108000), P('year', 399000)], updatedAt: '2026-12-07T03:00:00Z' } ] };
const S = (code, name, status, users, cost, extra) => Object.assign({ code, name, status, activeUsers: users, assignedUsers: 0, costUsd: cost,
  avgCostPerUserUsd: users ? cost / users : null, voiceCostUsd: 0, avgVoiceCostPerUserUsd: users ? 0 : null, voiceSeconds: 0, completedInterviews: 0,
  interruptedInterviews: 0, avgCostPerInterviewUsd: null, usersAtLimitPercent: 0, atLimit: {}, netMonthTnd: null, targetCostMinTnd: null,
  targetCostMaxTnd: null, avgCostPerUserTnd: null, costSharePercent: null, voiceWorstUsd: null, voiceSustainable: null, features: [] }, extra);
const PLAN_REPORT = { month: '2026-12', zone: 'Africa/Tunis', economics: { shareMinPercent: 25, shareMaxPercent: 30, vatPercent: 19, tndPerUsd: 3.1, voiceTokensPerSecond: 32 },
  voiceUsdPerMinute: 0.021, voiceCostedSeconds: 5400, heavy: [{ user: '7f3a9c21', plan: 'free', costUsd: 0.42, requests: 61, voiceSeconds: 1140, interviews: 2 }],
  plans: [S('free', 'Gratuit', 'active', 96, 3.84, { voiceSeconds: 41200, completedInterviews: 71, interruptedInterviews: 12, avgCostPerInterviewUsd: 0.031,
    usersAtLimitPercent: 18, atLimit: { chat: 4, voice: 11, interviews: 9 }, avgCostPerUserTnd: 0.124, voiceWorstUsd: 0.42,
    features: [{ task: 'practice.feedback', requests: 820, costUsd: 1.2 }, { task: 'cv.review', requests: 140, costUsd: 0.9 }] }),
  S('pro', 'Pro', 'disabled', 0, 0, { netMonthTnd: 16.723, targetCostMinTnd: 4.181, targetCostMaxTnd: 5.017, voiceWorstUsd: 1.26, voiceSustainable: true }),
  S('premium', 'Premium', 'disabled', 0, 0, { netMonthTnd: 33.529, targetCostMinTnd: 8.382, targetCostMaxTnd: 10.059, voiceWorstUsd: 3.15, voiceSustainable: true }) ] };
const VISITS = { from: DAYS[0], to: DAYS[29], timeZone: 'Africa/Tunis', retentionDays: 395, uniqueVisitors: 310, uniqueAnonymous: 240, activeAccounts: 70,
  newAccounts: 18, returningAccounts: 52, logins: 130, failedLogins: 4, dau: 9, wau: 31, mau: 70,
  days: DAYS.map((day, i) => ({ day, visitors: 10 + (i % 6), accounts: 3 + (i % 3), anonymous: 7 + (i % 4), pageViews: 40, logins: 4, newAccounts: 1 })),
  topPages: [{ path: '/', views: 400, visitors: 200 }, { path: '/app/offres/:id', views: 120, visitors: 40 }], referrers: [{ host: 'google.com', views: 80 }] };

const MY_STATS = { total: 14, stages: { to_send: 3, sent: 6, interview: 2, offer: 1, rejected: 2, dropped: 0 }, sent: 11, answered: 5, interviews: 3,
  responseRate: 45, interviewRate: 27, daysToAnswer: 6,
  weeks: ['2026-10-19', '2026-10-26', '2026-11-02', '2026-11-09', '2026-11-16', '2026-11-23', '2026-11-30', '2026-12-07']
    .map((start, i) => ({ start, added: [0, 1, 3, 2, 0, 4, 3, 1][i], sent: [0, 0, 2, 2, 1, 3, 2, 1][i] })) };

// Sample offers for the offers page and an employer page (layout only).
const OFFER = (n, title, company, location, extra) => Object.assign({ id: '00000000-0000-4000-9000-00000000000' + n, title, company, location,
  zone: 'tunisia', source: 'Keejob', url: 'https://example.com/' + n, remote: false, employmentType: '', postedAt: '2026-12-0' + n + 'T09:00:00Z',
  foundAt: '2026-12-0' + n + 'T10:00:00Z', score: 0, matched: [], missing: [], applicationId: null, fits: true, contracts: [], contractFits: null,
  links: [], validThrough: null, summary: null, why: null, needsProfile: false, facts: null, explain: [], inCountries: null }, extra);
const OFFERS = [
  OFFER(1, 'Développeur Angular confirmé', 'Vermeg', 'Tunis', { score: 67, matched: ['Angular', 'TypeScript'], missing: ['NgRx'], contracts: ['cdi'],
    facts: { country: 'TN', mode: 'hybrid', minYears: 3, salary: '2 500 DT', language: 'fr', relocation: false, sponsorship: null }, inCountries: true,
    explain: ['Compétences : vous en montrez 2 sur 3 citées.', 'Le titre est proche du poste visé.', 'Contrat : CDI, comme vous le cherchez.',
      'Dans un de vos pays : Tunisie.', 'L’offre demande 3 ans d’expérience.'] }),
  OFFER(2, 'Full-stack Engineer (Java / Angular)', 'Berlin Labs', 'Berlin, Germany', { zone: 'world', score: 50, matched: ['Java', 'Angular'],
    missing: ['Kubernetes', 'Kafka'], facts: { country: 'DE', mode: 'onsite', minYears: 5, salary: null, language: 'en', relocation: true, sponsorship: true },
    inCountries: false, explain: ['Compétences : vous en montrez 2 sur 4 citées.', 'Hors de vos pays : Allemagne.', 'L’offre demande 5 ans d’expérience.'] }),
  OFFER(3, 'Stagiaire PFE développement web', 'Sofrecom Tunisie', 'Ariana', { contracts: ['stage'], remote: true,
    facts: { country: 'TN', mode: 'remote', minYears: null, salary: null, language: 'fr', relocation: false, sponsorship: null }, inCountries: true,
    explain: ['Dans un de vos pays : Tunisie.'] }),
];
const F = (value, offers) => ({ value, offers });
const SEARCH = { items: OFFERS, total: 3, keywords: ['Développeur Angular'], lastRun: '2026-12-08T06:00:00Z', sources: [{ name: 'Keejob', offers: 3 }],
  countries: ['TN', 'FR'],
  facets: { days: [F('7', 3)], contracts: [F('cdi', 1), F('stage', 1), F('autre', 1)], remote: 1, cities: [F('Tunis', 1), F('Ariana', 1)],
    sources: [F('Keejob', 3)], countries: [F('TN', 2), F('DE', 1)], modes: [F('hybrid', 1), F('onsite', 1), F('remote', 1)],
    experience: [F('2-4', 1), F('5+', 1)], languages: [F('fr', 2), F('en', 1)], skills: [F('Angular', 2), F('Java', 1), F('TypeScript', 1)],
    salary: 1, relocation: 1, sponsorship: 1 } };
const COMPANY = { name: 'Vermeg', slug: 'vermeg', offers: 1, places: ['Tunis'], countries: ['TN'], sources: ['Keejob'], contracts: ['cdi'],
  modes: ['hybrid'], firstSeen: '2026-11-20', lastSeen: '2026-12-01', items: [OFFERS[0]] };

// Phase 4: the career assistant, a real interview in Italian with its report, and a guided one to compare.
const T = (name, label, summary, ok = true, args) => ({ name, label, ok, summary, ...(args ? { args } : {}) });
const CARD = (o) => ({ id: o.id, title: o.title, company: o.company, location: o.location, url: o.url || 'https://www.keejob.com/', score: o.score || 0,
  matched: o.matched || [], missing: o.missing || [], explain: [], contracts: o.contracts || [], mode: o.mode || null, country: o.country || 'TN',
  salary: null, applied: false });
const A_MSGS = [
  { id: 'm1', role: 'user', text: 'Trouve-moi des offres Angular en télétravail', tools: [], cards: [], createdAt: '2026-12-08T09:00:00Z' },
  { id: 'm2', role: 'assistant', text: 'J’ai trouvé 3 offres qui vous correspondent. La meilleure est chez Vermeg (82 %) : votre profil couvre Angular et TypeScript. Il vous manque surtout RxJS : ajoutez un projet qui l’utilise dans votre CV avant de postuler.',
    tools: [T('search_offers', 'Recherche d’offres', '3 offres', true, { q: 'Angular' }), T('profile', 'Votre profil', 'lu')],
    cards: OFFERS.map(CARD), createdAt: '2026-12-08T09:00:05Z' },
  { id: 'm3', role: 'user', text: 'Et mon CV, il est prêt ?', tools: [], cards: [], createdAt: '2026-12-08T09:01:00Z' },
  { id: 'm4', role: 'assistant', text: 'Votre CV obtient 74/100. À corriger d’abord :\n1. Ajoutez des chiffres à vos expériences.\n2. Raccourcissez le résumé à 3 lignes.\n3. Mettez vos compétences Angular en haut.',
    tools: [T('cv_analysis', 'Analyse du CV', '74/100'), T('interview_history', 'Vos entretiens', 'indisponible', false)], cards: [], createdAt: '2026-12-08T09:01:06Z' },
];
const THREADS = [
  { id: 'th-1', title: 'Offres Angular en télétravail', createdAt: '2026-12-08T09:00:00Z', updatedAt: '2026-12-08T09:01:06Z', messages: 4 },
  { id: 'th-2', title: 'Préparer l’entretien chez Vermeg', createdAt: '2026-12-05T15:00:00Z', updatedAt: '2026-12-05T15:04:00Z', messages: 2 },
];
const FB = (a, s, e, v) => ({ answers: { score: a, comment: 'Vous répondez à la question.' }, structure: { score: s, comment: 'Plan clair.' },
  examples: { score: e, comment: 'Ajoutez un chiffre.' }, verdict: v, strengths: ['Réponse directe'], improve: ['Donnez un résultat chiffré'] });
const Q = (id, position, kind, text, answer, feedback, expects = 'Un exemple concret avec un résultat.') => ({ id, position, kind, text, expects, answer,
  answeredAt: '2026-12-08T10:00:00Z', feedback, feedbackAt: feedback ? '2026-12-08T10:00:10Z' : null, feedbackError: null, metrics: null, takes: 1 });
const REAL = { id: 'aaaaaaaa-0000-4000-8000-000000000001', source: 'general', title: 'Entretien général', offerId: null, exerciseId: null, language: 'it', thinkSeconds: 0, mode: 'text',
  status: 'done', style: 'real', planned: 3, createdAt: '2026-12-08T10:00:00Z', finishedAt: '2026-12-08T10:20:00Z',
  summary: { total: 3, answered: 3, score: 3.4, scores: { answers: 3.7, structure: 3.3, examples: 3.0 },
    report: { verdict: 'Candidato solido, ma le risposte mancano di risultati misurabili.', strengths: ['Presentazione chiara', 'Buona motivazione per il ruolo'],
      improve: ['Usa il metodo STAR', 'Cita numeri concreti'], recruiter: 'Un selezionatore vorrebbe capire meglio il tuo impatto nei progetti.',
      next: ['Allenati sulle domande comportamentali', 'Prepara due esempi con risultati'] } },
  questions: [
    Q('q1', 1, 'intro', 'Mi parli di lei.', 'Sono uno sviluppatore full-stack…', FB(4, 3, 3, 'Buona introduzione')),
    Q('q2', 2, 'behavioral', 'Mi racconti un conflitto in un team.', 'Nel mio stage…', FB(3, 3, 3, 'Manca il risultato')),
    Q('q3', 3, 'motivation', 'Perché vuole lavorare con noi?', 'Perché…', FB(4, 4, 3, 'Motivazione chiara')),
  ] };
const GUIDED = { ...REAL, id: 'aaaaaaaa-0000-4000-8000-000000000002', title: 'Entretien général', language: 'fr', style: 'guided', createdAt: '2026-12-01T10:00:00Z',
  finishedAt: '2026-12-01T10:20:00Z', summary: { total: 3, answered: 3, score: 2.8, scores: { answers: 3.0, structure: 2.7, examples: 2.7 } },
  questions: [Q('g1', 1, 'intro', 'Parlez-moi de vous.', 'Je suis développeur…', FB(3, 3, 2, 'Trop long')),
    Q('g2', 2, 'motivation', 'Pourquoi nous ?', 'Parce que…', FB(3, 3, 3, 'Correct'))] };
const OPEN_REAL = { ...REAL, id: 'aaaaaaaa-0000-4000-8000-000000000003', status: 'open', summary: null, finishedAt: null,
  questions: [Q('o1', 1, 'intro', 'Mi parli di lei.', null, null), Q('o2', 2, 'behavioral', 'Mi racconti un conflitto in un team.', null, null)]
    .map((q) => ({ ...q, answeredAt: null, expects: null })) };
const PSESSIONS = [REAL, GUIDED, OPEN_REAL];
const ITEM = (s) => ({ id: s.id, source: s.source, title: s.title, mode: s.mode, status: s.status, createdAt: s.createdAt, total: s.questions.length,
  answered: s.questions.filter((q) => q.answer).length, score: s.summary ? s.summary.score : null, style: s.style, language: s.language });
const PHOME = { pass: null, freePerWeek: 3, freeLeft: null, period: 'month', open: 1, sessions: PSESSIONS.map(ITEM) };

// Phase 5: notifications, support, working abroad (the checklists come from career's own file).
const ABROAD = JSON.parse(require('fs').readFileSync(require('path').join(__dirname, '../services/career/src/main/resources/abroad/countries.json'), 'utf8'));
const ABROAD_DONE = new Set(['situation']);
const NOTES = [
  { id: 'n1', kind: 'support_reply', title: 'Réponse du support', body: 'Nous avons répondu à votre demande « Mon CV ne s’importe pas ».', link: '/aide/demandes/aaaaaaaa-0000-4000-8000-0000000000a1', createdAt: '2026-12-08T15:00:00Z', readAt: null },
  { id: 'n2', kind: 'practice_report', title: 'تقريرك جاهز', body: 'تقرير حصة التدريب جاهز.', link: '/app/entrainement', createdAt: '2026-12-08T11:00:00Z', readAt: null },
  { id: 'n3', kind: 'coach_message', title: 'Nouveau message', body: 'Vous avez reçu un nouveau message dans nextrole.', link: '/app/messages', createdAt: '2026-12-07T09:00:00Z', readAt: '2026-12-07T10:00:00Z' },
];
const PREFS = { email: true, sms: false, phone: null, language: 'fr', muted: [] };
const REQ = { id: 'aaaaaaaa-0000-4000-8000-0000000000a1', topic: 'cv', subject: 'Mon CV ne s’importe pas', status: 'answered', createdAt: '2026-12-08T10:00:00Z',
  updatedAt: '2026-12-08T15:00:00Z', messages: 2, lastAuthor: 'admin' };
const THREAD = { request: REQ, email: 'demo@nextrole.test', name: 'Compte de démo', guest: false, messages: [
  { id: 'sm1', author: 'user', text: 'Le PDF reste vide après l’import.', createdAt: '2026-12-08T10:00:00Z' },
  { id: 'sm2', author: 'admin', text: 'Bonjour, votre PDF est une image scannée. Exportez-le depuis Word, ou remplissez le profil à la main.', createdAt: '2026-12-08T15:00:00Z', mail: 'sent' },
  { id: 'sm3', author: 'user', text: 'شكرا، نجربها.', createdAt: '2026-12-08T15:10:00Z' }] };
const PROVIDERS = { email: { chosen: 'brevo', effective: 'brevo', problem: null }, sms: { chosen: 'off', effective: 'off', problem: null },
  last7Days: { 'email.sent': 12, 'email.skipped': 3 }, notifications7Days: 15, supportEmail: 'support@example.com', contactEmail: 'contact@example.com',
  sentToday: { code: 6, notification: 4, support: 2, answer: 1 }, dailyLimit: 300,
  last: [{ channel: 'email', status: 'sent', provider: 'brevo', error: null, kind: 'support_new', createdAt: '2026-12-13T15:02:00Z' },
    { channel: 'email', status: 'pending', provider: 'brevo', error: 'daily_limit', kind: 'practice_report', createdAt: '2026-12-13T15:01:00Z' },
    { channel: 'email', status: 'skipped', provider: 'brevo', error: 'not_confirmed', kind: 'support_reply', createdAt: '2026-12-08T15:00:00Z' }] };
/** Sign-up and sign-in by code (layout only): 123456 opens the account, any other code is refused. */
const CODE = '123456';
const ME = { id: '00000000-0000-0000-0000-000000000001', email: 'demo@nextrole.test', displayName: 'Compte de démo', role: 'candidate', locale: 'fr', hasPassword: true };
const body = (req) => new Promise((done) => { let t = ''; req.on('data', (c) => (t += c)).on('end', () => { try { done(JSON.parse(t || '{}')); } catch { done({}); } }); });
const refuse = (res, status, code, message) => { res.statusCode = status; return json(res, { error: code, message }); };
async function signIn(req, res) {
  const b = await body(req);
  if (req.url.endsWith('/auth/register')) { res.statusCode = 202; return json(res, { next: 'code' }); }
  if (req.url.endsWith('/password/forgot')) { res.statusCode = 202; return json(res, {}); }
  if (!b.code && req.url.endsWith('/auth/login')) return refuse(res, 403, 'email_not_verified', 'Votre adresse n’est pas encore confirmée.');
  if (b.code !== CODE) return refuse(res, 400, 'wrong_code', 'Ce code n’est pas bon, ou il a expiré.');
  res.setHeader('Set-Cookie', 'mockrole=candidate; Path=/');
  return json(res, ME);
}
function abroadDetail(code) {
  const c = ABROAD.countries.find((x) => x.code === code);
  return c && { country: c, checked: ABROAD.checked, centres: ABROAD.centres, advice: ABROAD.advice, done: [...ABROAD_DONE] };
}

// « Candidatures automatiques » (layout only): a person who starts (cookie mockauto=new), or one whose daily run is on.
const LETTER = 'Madame, Monsieur,\n\nVotre annonce demande un développeur Java et Angular. J’ai construit deux applications avec ces outils pendant mon projet de fin d’études.\n\nJe serais heureux d’en parler avec vous.\n\nCordialement,\nCompte de démo';
const AITEM = (n, o) => Object.assign({ id: 'aaaaaaaa-0000-4000-9000-00000000000' + n, jobId: null, applicationId: 'bbbbbbbb-0000-4000-9000-00000000000' + n, channel: 'mail',
  title: 'Développeur Java', company: 'Entreprise Exemple', url: 'https://example.com/' + n, to: 'recrutement@example.com', subject: 'Candidature : Développeur Java',
  body: LETTER + '\n\nPièce jointe : mon CV (PDF).', checkWords: [], status: 'review', error: null, createdAt: '2026-12-12T08:05:00Z', sentAt: null }, o);
const AUTO = {
  items: [AITEM(1, {}), AITEM(2, { title: 'Ingénieur logiciel full-stack (Spring Boot, Angular, PostgreSQL)', company: 'Société Démonstration', to: 'contact@example.com', checkWords: ['Kubernetes', 'anglais courant'], error: 'check_address' }),
    AITEM(3, { channel: 'site', title: 'Développeur web confirmé', company: 'Agence Test', to: null, subject: null, body: LETTER }),
    AITEM(4, { title: 'Développeur back-end', company: 'Studio Exemple', status: 'failed', error: 'gmail_unavailable' }),
    AITEM(5, { title: 'Analyste développeur', company: 'Atelier Exemple', status: 'sent', sentAt: '2026-12-11T08:10:00Z' }),
    AITEM(6, { title: 'Intégrateur web', company: 'Agence Test', channel: 'site', to: null, status: 'skipped' })],
  settings: { enabled: true, mode: 'review', perDay: 3, hour: 9, zone: 'tunisia', withoutEmail: true, keywords: ['Développeur Java', 'Développeur full-stack'], cities: ['Tunis'], contracts: ['cdi'], lang: 'offer' },
  pdf: { name: 'CV - Compte de démo.pdf', size: 184320, at: '2026-12-10T10:00:00Z' }, gmail: true,
};
const fresh = (req) => /mockauto=new/.test(req.headers.cookie || '');
const autoView = (req) => {
  const n = fresh(req);
  const s = n ? { ...AUTO.settings, enabled: false, keywords: [], cities: [], contracts: [] } : AUTO.settings;
  const gmail = { available: true, connected: n ? false : AUTO.gmail, broken: false, sentToday: n ? 0 : 1, dailyLimit: 20 };
  const pdf = n ? null : AUTO.pdf;
  return { settings: s, cvPdf: pdf, gmail, missing: [...(gmail.connected ? [] : ['gmail']), ...(pdf ? [] : ['cv_pdf']), ...(s.keywords.length ? [] : ['keywords'])],
    running: false, lastRunAt: n ? null : '2026-12-12T08:02:00Z', lastResult: n ? null : { status: 'done', offers: 4, review: 3, site: 1, sent: 0, failed: 0 },
    nextRunAt: s.enabled ? '2026-12-13T08:00:00Z' : null, waiting: n ? 0 : 4, suggested: { keywords: ['Développeur full-stack'], cities: ['Tunis'] } };
};

function json(res, body) {
  res.setHeader('Content-Type', 'application/json');
  res.end(JSON.stringify(body));
  return false;
}

module.exports = {
  '/api': {
    target: 'http://localhost:3400',
    secure: false,
    changeOrigin: true,
    bypass(req, res) {
      if (req.url === '/api/account/gmail' && req.method === 'GET') return json(res, fresh(req) ? { available: true, connected: false, email: null, connectedAt: null, broken: false, sentToday: 0, dailyLimit: 20 }
        : { available: true, connected: true, email: 'demo@example.com', connectedAt: '2026-12-10T09:00:00Z', broken: false, sentToday: 1, dailyLimit: 20 });
      if (req.url.startsWith('/api/career/auto-apply')) {
        const [, , , , part, id, action] = req.url.split('/');
        const item = AUTO.items.find((x) => x.id === id);
        if (part === 'items' && item) {
          Object.assign(item, action === 'skip' ? { status: 'skipped', error: null } : { status: 'sent', error: null, sentAt: new Date().toISOString() });
          return json(res, item);
        }
        if (part === 'items') return json(res, fresh(req) ? [] : AUTO.items);
        if (req.method === 'PUT') {
          return new Promise((done) => {
            let text = '';
            req.on('data', (c) => (text += c)).on('end', () => { AUTO.settings = JSON.parse(text); done(json(res, autoView(req))); });
          });
        }
        return json(res, autoView(req));
      }
      if (req.url.startsWith('/api/career/assistant/')) {
        if (req.method === 'DELETE') { res.statusCode = 204; res.end(); return false; }
        if (req.method === 'POST') return json(res, { threadId: 'th-1', title: THREADS[0].title, messages: A_MSGS });
        if (req.url.endsWith('/threads')) return json(res, THREADS);
        const id = req.url.split('/').pop();
        const t = THREADS.find((x) => x.id === id);
        return t ? json(res, { threadId: t.id, title: t.title, messages: t.id === 'th-1' ? A_MSGS : A_MSGS.slice(0, 2) }) : (res.statusCode = 404, json(res, { error: 'not_found' }));
      }
      if (req.url.startsWith('/api/career/abroad/') && req.method === 'PUT') {
        const [, , , , code, , step] = req.url.split('/');
        if (ABROAD_DONE.has(step)) ABROAD_DONE.delete(step); else ABROAD_DONE.add(step);
        return json(res, abroadDetail(code));
      }
      if (req.url.startsWith('/api/account/notifications') && req.method !== 'GET') {
        if (req.method === 'PUT') return json(res, PREFS);
        if (req.method === 'DELETE') { res.statusCode = 204; res.end(); return false; }
        res.statusCode = req.url.endsWith('read-all') ? 200 : 204;
        return req.url.endsWith('read-all') ? json(res, { read: 1 }) : (res.end(), false);
      }
      if (req.method === 'POST' && /^\/api\/account\/auth\/(register|login|password\/(forgot|reset))$/.test(req.url)) return signIn(req, res);
      if (req.url.startsWith('/api/account/support/contact') && req.method === 'POST') { res.statusCode = 201; return json(res, { id: REQ.id, followed: true }); }
      if (req.url.startsWith('/api/account/support/requests/') && req.method === 'POST') return json(res, THREAD);
      if (req.url.startsWith('/api/account/admin/support/') && req.method === 'POST') return json(res, THREAD);
      if (req.url.startsWith('/api/account/admin/notifications/test')) return json(res, { sent: true });
      if (req.method !== 'GET') return undefined;
      if (req.url === '/api/coach/practice') return json(res, PHOME);
      if (req.url === '/api/career/abroad') return json(res, { checked: ABROAD.checked, countries: ABROAD.countries.map((c) => ({ code: c.code, name: c.name,
        steps: c.steps.length, sources: c.sources.length, done: c.code === 'FR' ? ABROAD_DONE.size : 0 })) });
      if (req.url.startsWith('/api/career/abroad/')) { const d = abroadDetail(req.url.split('/')[4]); if (d) return json(res, d); res.statusCode = 404; return json(res, {}); }
      if (req.url === '/api/account/notifications/unread') return json(res, { unread: 2 });
      if (req.url === '/api/account/notifications/preferences') return json(res, PREFS);
      if (req.url === '/api/account/notifications') return json(res, { items: NOTES, unread: 2 });
      if (req.url === '/api/account/support/info') return json(res, { email: 'support@example.com', contactEmail: 'contact@example.com', answerDays: 2, emailActive: true, smsActive: false });
      if (req.url === '/api/account/support/requests') return json(res, [REQ]);
      if (req.url.startsWith('/api/account/support/requests/')) return json(res, THREAD);
      if (req.url.startsWith('/api/account/admin/support/')) return json(res, THREAD);
      if (req.url.startsWith('/api/account/admin/support')) return json(res, { items: [REQ, { ...REQ, id: 'aaaaaaaa-0000-4000-8000-0000000000a2', subject: 'Question sur un coach', status: 'open', lastAuthor: 'user', topic: 'coaching' }], counts: { open: 1, answered: 1, closed: 0 } });
      if (req.url === '/api/account/admin/notifications') return json(res, PROVIDERS);
      if (req.url.startsWith('/api/coach/practice/sessions/')) {
        const s = PSESSIONS.find((x) => x.id === req.url.split('/')[5]);
        if (s) return json(res, s);
      }
      if (req.url.startsWith('/api/account/me')) {
        const role = (/mockrole=(\w+)/.exec(req.headers.cookie || '') || [])[1] || 'candidate';
        if (role === 'guest') { res.statusCode = 401; return json(res, { error: 'unauthorized' }); }
        return json(res, { id: '00000000-0000-0000-0000-000000000001', email: 'demo@nextrole.test', displayName: 'Compte de démo', role, locale: 'fr', hasPassword: true });
      }
      if (req.url === '/api/career/interview') return json(res, INTERVIEW);
      if (req.url === '/api/career/profile') return json(res, PROFILE);
      if (req.url.startsWith('/api/career/search/companies/vermeg')) return json(res, COMPANY);
      if (req.url.startsWith('/api/career/search/companies/')) { res.statusCode = 404; return json(res, { error: 'not_found' }); }
      if (req.url.startsWith('/api/career/search?')) return json(res, SEARCH);
      if (req.url.startsWith('/api/ai/admin/usage/summary')) return json(res, USAGE);
      if (req.url.startsWith('/api/ai/admin/usage/logs')) return json(res, { lines: USAGE.topOperations, total: 2, page: 0, size: 25 });
      if (req.url.startsWith('/api/ai/admin/usage/prices')) return json(res, PRICES);
      if (req.url.startsWith('/api/ai/admin/usage/limits')) return json(res, LIMITS);
      if (req.url.startsWith('/api/account/admin/analytics')) return json(res, VISITS);
      if (req.url.startsWith('/api/ai/usage/me')) return json(res, USAGE_ME);
      if (req.url.startsWith('/api/career/stats')) return json(res, MY_STATS);
      if (req.url.startsWith('/api/account/admin/plans')) return json(res, PLANS);
      if (req.url.startsWith('/api/ai/admin/usage/plans')) return json(res, PLAN_REPORT);
      if (req.url.startsWith('/api/ai/voice/sessions') && req.method === 'POST')
        return json(res, req.url.endsWith('/beat') || req.url.endsWith('/end') ? { usedSeconds: 0, leftSeconds: 540, stop: false, reason: null }
          : { id: '00000000-0000-4000-8000-000000000001', grantedSeconds: 60, sessionLeftSeconds: 600, limitedBy: 'day' });
      return undefined;
    },
  },
};
