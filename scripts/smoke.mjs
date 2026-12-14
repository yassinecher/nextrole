// Checks sign-in and roles through Traefik and the gateway, like the browser does
// (CSRF cookie and header, HttpOnly session cookie). Uses the seeded accounts of .env and prints
// only the steps and HTTP statuses: never an e-mail, a password, a cookie or a token.
// Usage: node scripts/smoke.mjs [baseUrl]   (default http://localhost:3400)
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const base = process.argv[2] || 'http://localhost:3400';
const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const env = new Map();
for (const line of readFileSync(join(root, '.env'), 'utf8').split(/\r?\n/)) {
  const m = /^([A-Z0-9_]+)=(.*)$/.exec(line);
  if (m) env.set(m[1], m[2]);
}

class Browser {
  cookies = new Map();
  async call(method, path, body) {
    const headers = { Origin: base, Accept: 'application/json' };
    if (this.cookies.size) headers.Cookie = [...this.cookies].map(([k, v]) => `${k}=${v}`).join('; ');
    if (this.cookies.has('XSRF-TOKEN')) headers['X-XSRF-TOKEN'] = this.cookies.get('XSRF-TOKEN');
    if (body) headers['Content-Type'] = 'application/json';
    const res = await fetch(base + path, { method, headers, body: body ? JSON.stringify(body) : undefined, redirect: 'manual' });
    for (const cookie of res.headers.getSetCookie()) {
      const [pair, ...attrs] = cookie.split(';');
      const [name, value] = pair.split('=');
      if (attrs.some((a) => /max-age=0/i.test(a.trim())) || value === '') this.cookies.delete(name);
      else this.cookies.set(name, value);
    }
    const text = await res.text();
    let json = null;
    try { json = text ? JSON.parse(text) : null; } catch { /* not JSON */ }
    return { status: res.status, json, setCookie: res.headers.getSetCookie() };
  }
}

const rows = [];
let failed = 0;
const check = (step, got, expected, extra = '') => {
  const ok = got === expected;
  if (!ok) failed++;
  rows.push({ étape: step, attendu: expected, reçu: got, ok: ok ? 'oui' : 'NON', ...(extra ? { note: extra } : {}) });
};

const signIn = async (who, emailKey, passwordKey) => {
  const b = new Browser();
  check(`${who} : jeton CSRF`, (await b.call('GET', '/api/csrf')).status, 204);
  const login = await b.call('POST', '/api/account/auth/login', { email: env.get(emailKey), password: env.get(passwordKey) });
  const httpOnly = login.setCookie.some((c) => c.startsWith('nr_session=') && /httponly/i.test(c));
  check(`${who} : connexion`, login.status, 200, httpOnly ? 'cookie HttpOnly' : 'cookie NON HttpOnly');
  return b;
};

const admin = await signIn('admin', 'SEED_ADMIN_EMAIL', 'SEED_ADMIN_PASSWORD');
check('admin : /me rôle', (await admin.call('GET', '/api/account/me')).json?.role, 'admin');
check('admin : liste des comptes', (await admin.call('GET', '/api/account/admin/users')).status, 200);

const candidate = await signIn('candidat', 'E2E_CANDIDATE_EMAIL', 'E2E_CANDIDATE_PASSWORD');
check('candidat : /me rôle', (await candidate.call('GET', '/api/account/me')).json?.role, 'candidate');
{
  const me = (await candidate.call('GET', '/api/account/me')).json;
  const saved = await candidate.call('PUT', '/api/account/me', { displayName: me?.displayName, locale: me?.locale ?? 'fr' });
  check('candidat : paramètres, profil enregistré', saved.status, 200);
}
check('candidat : liste des comptes refusée', (await candidate.call('GET', '/api/account/admin/users')).status, 403);

const coach = await signIn('coach', 'E2E_COACH_EMAIL', 'E2E_COACH_PASSWORD');
check('coach : /me rôle', (await coach.call('GET', '/api/account/me')).json?.role, 'coach');

const anonymous = new Browser();
check('sans session : /me', (await anonymous.call('GET', '/api/account/me')).status, 401);
check('sans jeton CSRF : connexion refusée', (await anonymous.call('POST', '/api/account/auth/login', { email: 'x@y.z', password: 'x' })).status, 403);

// Phase 1: admin pages (S18, S20, S21) and the events between services.
const users = await admin.call('GET', '/api/account/admin/users?q=example&role=all');
check('admin : recherche de comptes', users.status, 200, `${users.json?.total ?? '?'} trouvés`);
check('admin : comptes par rôle', typeof users.json?.byRole?.candidate, 'number');
const journal = await admin.call('GET', '/api/account/admin/audit?kind=auth');
check('admin : journal des connexions', journal.json?.items?.some((e) => e.action === 'account.login'), true);
check('candidat : journal refusé', (await candidate.call('GET', '/api/account/admin/audit')).status, 403);
const overview = await admin.call('GET', '/api/ai/admin/overview');
check('admin : IA, vue d’ensemble', overview.status, 200, `${overview.json?.providers?.length ?? 0} fournisseur(s), ${overview.json?.models?.length ?? 0} modèle(s)`);
check('candidat : IA admin refusée', (await candidate.call('GET', '/api/ai/admin/overview')).status, 403);
const model = overview.json?.models?.find((m) => m.enabled);
if (model) {
  const probe = await admin.call('POST', `/api/ai/admin/models/${model.id}/test`);
  check('admin : test d’un modèle', probe.status, 200, probe.json?.ok ? `répond en ${probe.json.ms} ms` : `ne répond pas : ${probe.json?.error}`);
}
if (overview.json?.settings) {
  // Same values again: changes nothing, but ai writes a journal line that travels through RabbitMQ to account.
  const settings = overview.json.settings;
  check('admin : limites de l’IA', (await admin.call('PUT', '/api/ai/admin/settings', settings)).status, 200);
  let arrived = false;
  for (let i = 0; i < 20 && !arrived; i++) {
    await new Promise((r) => setTimeout(r, 500));
    const ai = await admin.call('GET', '/api/account/admin/audit?kind=ai');
    arrived = ai.json?.items?.some((e) => e.action === 'ai.settings_updated' && Date.now() - Date.parse(e.at) < 30_000) ?? false;
  }
  check('événements : ai → RabbitMQ → journal', arrived, true);
}

// Phase 2: the practice room with the real models. The session is deleted at the end, so the
// candidate's free sessions of the week stay as they were.
const home = await candidate.call('GET', '/api/coach/practice');
check('candidat : salle d’entraînement', home.status, 200, home.json?.pass ? 'Pass actif' : `${home.json?.freeLeft} séance(s) gratuite(s)`);
if (home.json?.pass || home.json?.freeLeft > 0) {
  const started = Date.now();
  const session = await candidate.call('POST', '/api/coach/practice/sessions', { source: 'general', count: 1, language: 'fr' });
  check('candidat : questions de l’IA', session.status, 201, `${session.json?.questions?.length ?? 0} question(s) en ${Math.round((Date.now() - started) / 1000)} s`);
  const q = session.json?.questions?.[0];
  if (q) {
    const t = Date.now();
    const answered = await candidate.call('PUT', `/api/coach/practice/sessions/${session.json.id}/questions/${q.id}/answer`, {
      answer: 'Dans mon dernier projet, j’ai construit une API de réservation. Les temps de réponse étaient trop longs ; j’ai ajouté un cache et des index. Résultat : les pages se chargent deux fois plus vite.',
    });
    check('candidat : avis de l’IA', answered.json?.feedback ? 'avis' : answered.json?.feedbackError ?? answered.status, 'avis',
      `${Math.round((Date.now() - t) / 1000)} s`);
    check('candidat : séance effacée', (await candidate.call('DELETE', `/api/coach/practice/sessions/${session.json.id}`)).status, 204);
  }
}

// Phase 4: interview types and languages are checked without an AI call (a 400 comes before any question is written).
check('candidat : type d’entretien inconnu refusé', (await candidate.call('POST', '/api/coach/practice/sessions',
  { source: 'general', count: 1, language: 'de', style: 'zz' })).status, 400);
check('candidat : langue inconnue refusée', (await candidate.call('POST', '/api/coach/practice/sessions',
  { source: 'general', count: 1, language: 'pt', style: 'real' })).status, 400);
const progress = await candidate.call('GET', '/api/coach/practice/progress');
check('candidat : mes progrès', progress.status, 200);

// Phase 2b: coaching. The E2E coach applies once and the admin approves (both only the first time);
// a format and weekly hours exist; the candidate finds the coach and its free slots. Nothing is booked.
const coachId = (await coach.call('GET', '/api/account/me')).json?.id;
let application = await coach.call('GET', '/api/coach/applications/me');
if (application.status === 404) {
  application = await coach.call('POST', '/api/coach/applications', {
    job: 'Responsable RH', experience: '5to10', specialties: ['hr', 'first_job'],
    motivation: 'Aider les jeunes diplômés à réussir leurs premiers entretiens.', charter: true,
  });
  check('coach : candidature envoyée', application.status, 201);
}
if (application.json?.status === 'pending') {
  check('admin : vérifications du coach', (await admin.call('PATCH', `/api/coach/admin/coaches/${coachId}`,
    { identityOk: true, backgroundOk: true, callAt: new Date().toISOString() })).status, 200);
  check('admin : coach validé', (await admin.call('POST', `/api/coach/admin/coaches/${coachId}/decision`, { decision: 'approve' })).json?.status, 'approved');
}
check('admin : coachs à vérifier', (await admin.call('GET', '/api/coach/admin/coaches?status=pending')).status, 200);
const proProfile = await coach.call('GET', '/api/coach/pro/profile');
check('coach : profil public', proProfile.status, 200);
if (proProfile.json && !proProfile.json.formats.length) {
  await coach.call('PUT', '/api/coach/pro/profile', {
    headline: 'Responsable RH · recrutement tech', city: 'Tunis', languages: ['fr', 'en'], specialties: ['hr', 'first_job'],
    bio: 'Dix ans de recrutement dans le numérique. Je fais passer l’entretien comme en vrai, puis on reprend chaque réponse.',
  });
  check('coach : format ajouté', (await coach.call('POST', '/api/coach/pro/formats', {
    title: 'Simulation d’entretien RH', description: 'Un entretien comme en vrai, puis un retour sur chaque réponse.',
    minutes: 60, sessions: 1, priceMillimes: 60000, active: true,
  })).status, 201);
}
if (proProfile.json && !proProfile.json.availability.length) {
  const windows = [1, 2, 3, 4, 5].map((weekday) => ({ weekday, startMinute: 18 * 60, endMinute: 21 * 60 }));
  windows.push({ weekday: 6, startMinute: 9 * 60, endMinute: 13 * 60 });
  check('coach : disponibilités', (await coach.call('PUT', '/api/coach/pro/availability', { windows })).status, 200);
}
const proHome = await coach.call('GET', '/api/coach/pro/home');
check('coach : tableau de bord', proHome.status, 200, `${proHome.json?.stats?.requests ?? '?'} demande(s)`);
const directory = await candidate.call('GET', '/api/coach/coaches');
const card = directory.json?.find?.((c) => c.id === coachId);
check('candidat : le coach est dans l’annuaire', !!card, true, `${directory.json?.length ?? 0} coach(s)`);
if (card) {
  const format = (await candidate.call('GET', `/api/coach/coaches/${card.id}`)).json?.formats?.find((f) => f.active);
  const slots = await candidate.call('GET', `/api/coach/coaches/${card.id}/slots?formatId=${format?.id}&days=14`);
  check('candidat : créneaux libres', slots.status, 200, `${slots.json?.length ?? 0} créneau(x)`);
}
check('candidat : mes réservations', (await candidate.call('GET', '/api/coach/bookings')).status, 200);
check('candidat : messages', (await candidate.call('GET', '/api/coach/messages')).status, 200);
check('candidat : espace coach refusé', (await candidate.call('GET', '/api/coach/pro/home')).status, 403);

// Phase 3: payments (Konnect sandbox). Without the demo keys in .env, starting a payment answers 503;
// with them, a Pass 7 jours page opens (the same page is reused for 30 minutes). Nothing is paid here.
const passes = await candidate.call('GET', '/api/account/payments/passes');
check('candidat : prix des pass', passes.json?.passes?.length, 3, passes.json?.ready ? 'Konnect prêt' : 'clés Konnect absentes');
const order = await candidate.call('POST', '/api/account/payments', { kind: 'pass', days: 7 });
check('candidat : ouvrir un paiement', order.status, passes.json?.ready ? 201 : 503,
  order.json?.payUrl ? `page ${new URL(order.json.payUrl).host}` : order.json?.error ?? '');
check('candidat : revenus refusés', (await candidate.call('GET', '/api/account/payments/earnings')).status, 403);
const earnings = await coach.call('GET', '/api/account/payments/earnings');
check('coach : revenus', earnings.status, 200, `${earnings.json?.count ?? '?'} paiement(s) ce mois`);
const back = await anonymous.call('GET', '/api/account/payments/konnect/return?payment_ref=inconnu');
check('retour Konnect inconnu', back.status, 302);

// Phase 4: career. Only reads: the profile, the onboarding interview and the CV (404 while there is none).
// Nothing of their content is printed.
const careerProfile = await candidate.call('GET', '/api/career/profile');
check('candidat : profil', careerProfile.status, 200, `complet à ${careerProfile.json?.completion ?? '?'} %`);
const onboarding = await candidate.call('GET', '/api/career/interview');
check('candidat : entretien de départ', [200, 404].includes(onboarding.status), true, onboarding.status === 200 ? onboarding.json?.status : 'pas commencé');
const myCv = await candidate.call('GET', '/api/career/cv');
check('candidat : CV', [200, 404].includes(myCv.status), true, myCv.status === 200 ? `version ${myCv.json?.version}` : 'pas encore de CV');
check('sans session : profil refusé', (await anonymous.call('GET', '/api/career/profile')).status, 401);

// Phase 5: applications and the deep search, read only (no run is started: it reads real sites).
const myApplications = await candidate.call('GET', '/api/career/applications');
check('candidat : candidatures', myApplications.status, 200, `${myApplications.json?.items?.length ?? '?'} candidature(s)`);
const offers = await candidate.call('GET', '/api/career/search?zone=all&limit=5');
check('candidat : offres de la recherche', offers.status, 200, `${offers.json?.total ?? '?'} offre(s)`);
const radar = await candidate.call('GET', '/api/career/search/companies');
check('candidat : radar des entreprises', radar.status, 200, `${radar.json?.total ?? '?'} entreprise(s)`);
// Phase 3: filters read from what the offers state, the score explained, an employer's page
const fa = offers.json?.facets ?? {};
check('candidat : filtres des offres', offers.status === 200 && Array.isArray(fa.countries) && Array.isArray(fa.modes) && Array.isArray(fa.skills), true,
  `${fa.countries?.length ?? '?'} pays, ${fa.modes?.length ?? '?'} mode(s), ${fa.skills?.length ?? '?'} compétence(s)`);
const byCountry = await candidate.call('GET', '/api/career/search?zone=all&limit=5&country=mine&mode=remote');
check('candidat : filtre pays et mode', byCountry.status, 200, `${byCountry.json?.total ?? '?'} offre(s)`);
const firstCo = radar.json?.items?.find((c) => c.slug);
if (firstCo) {
  const coPage = await candidate.call('GET', `/api/career/search/companies/${encodeURIComponent(firstCo.slug)}`);
  check('candidat : page entreprise', coPage.status === 200 && coPage.json?.offers >= 1, true, `${firstCo.name} : ${coPage.json?.offers ?? '?'} offre(s)`);
}
check('candidat : entreprise inconnue', (await candidate.call('GET', '/api/career/search/companies/zz-aucune-entreprise')).status, 404);
check('sans session : page entreprise refusée', (await anonymous.call('GET', '/api/career/search/companies/zz')).status, 401);
// « Candidatures automatiques »: reads only. Nothing is turned on, no Gmail is connected, no mail leaves.
const gmail = await candidate.call('GET', '/api/account/gmail');
check('candidat : Gmail', gmail.status, 200, !gmail.json?.available ? 'pas réglé sur ce serveur' : gmail.json.connected ? 'connecté' : 'prêt à connecter');
if (gmail.json?.available) {
  // Only the address of Google's page is made here; nobody goes there.
  const go = await candidate.call('POST', '/api/account/gmail/connect', {});
  const url = go.json?.url ? new URL(go.json.url) : null;
  check('candidat : Gmail, page de Google', url?.hostname, 'accounts.google.com');
  check('candidat : Gmail, envoyer seulement', (url?.searchParams.get('scope') ?? '').split(' ').filter((x) => x.includes('googleapis')).join(),
    'https://www.googleapis.com/auth/gmail.send');
}
check('sans session : Gmail refusé', (await anonymous.call('GET', '/api/account/gmail')).status, 401);
const auto = await candidate.call('GET', '/api/career/auto-apply');
check('candidat : candidatures automatiques', auto.status, 200, `manque : ${(auto.json?.missing ?? ['?']).join(', ') || 'rien'}`);
if (auto.json && !auto.json.gmail?.connected) {
  check('candidat : rien ne démarre sans Gmail', (await candidate.call('PUT', '/api/career/auto-apply', { ...auto.json.settings, enabled: true })).status, 409);
  check('candidat : rien ne se lance sans Gmail', (await candidate.call('POST', '/api/career/auto-apply/run', {})).status, 409);
}
check('sans session : candidatures automatiques refusées', (await anonymous.call('GET', '/api/career/auto-apply')).status, 401);
const autoParts = await Promise.all(['items', 'left', 'runs', 'overview'].map((x) => candidate.call('GET', `/api/career/auto-apply/${x}`)));
check('candidat : suivi des candidatures automatiques', autoParts.every((r) => r.status === 200) && autoParts[3].json.days?.length === 28, true);

// « Mes métiers »: the board is read, nothing is generated (it costs AI)
const paths = await candidate.call('GET', '/api/career/paths');
check('candidat : mes métiers', paths.status === 200 && Array.isArray(paths.json.paths) && Array.isArray(paths.json.questions), true);
check('candidat : métier inconnu', (await candidate.call('GET', '/api/career/paths/00000000-0000-4000-8000-000000000000')).status, 404);
check('sans session : mes métiers refusés', (await anonymous.call('GET', '/api/career/paths')).status, 401);
// What the profile says: company work, freelance work and internships counted apart
const known = await candidate.call('GET', '/api/career/profile/overview');
check('candidat : expérience comptée par type', known.status === 200 && 'experience' in known.json, true);
check('sans session : expérience refusée', (await anonymous.call('GET', '/api/career/profile/overview')).status, 401);
check('candidat : fiche d’une entreprise inconnue', (await candidate.call('GET', '/api/career/companies/zz-aucune-entreprise')).status, 404);
check('sans session : fiche entreprise refusée', (await anonymous.call('GET', '/api/career/companies/zz')).status, 401);
const firstOffer = offers.json?.items?.[0];
if (firstOffer) {
  const contact = await candidate.call('GET', `/api/career/search/${firstOffer.id}/contact`);
  check('candidat : contact d’une offre', contact.status === 200 && Array.isArray(contact.json.contacts), true);
  check('sans session : contact refusé', (await anonymous.call('GET', `/api/career/search/${firstOffer.id}/contact`)).status, 401);
}
check('de l’extérieur : envoi interne fermé', [403, 404, 405].includes((await anonymous.call('POST', '/internal/gmail/send', {})).status), true);
// Phase 4: the career assistant. Its history is read; a message is not sent (it would use the candidate's AI allowance).
const threads = await candidate.call('GET', '/api/career/assistant/threads');
check('candidat : conversations de l’assistant', threads.status === 200 && Array.isArray(threads.json), true, `${threads.json?.length ?? '?'} conversation(s)`);
check('candidat : message vide refusé', (await candidate.call('POST', '/api/career/assistant/messages', { text: '  ' })).status, 400);
check('candidat : conversation inconnue', (await candidate.call('GET', '/api/career/assistant/threads/00000000-0000-4000-8000-000000000000')).status, 404);
check('sans session : assistant refusé', (await anonymous.call('GET', '/api/career/assistant/threads')).status, 401);
// Phase 5: notifications, support and working abroad, read only (no request is opened, nothing is sent).
const bell = await candidate.call('GET', '/api/account/notifications/unread');
check('candidat : cloche des notifications', bell.status, 200, `${bell.json?.unread ?? '?'} non lue(s)`);
check('candidat : choix des notifications', (await candidate.call('GET', '/api/account/notifications/preferences')).status, 200);
check('sans session : notifications refusées', (await anonymous.call('GET', '/api/account/notifications')).status, 401);
const helpInfo = await anonymous.call('GET', '/api/account/support/info');
check('visiteur : page Aide', helpInfo.status, 200, `e-mail ${helpInfo.json?.emailActive ? 'actif' : 'non envoyé'}, SMS ${helpInfo.json?.smsActive ? 'actif' : 'non envoyé'}`);
await anonymous.call('GET', '/api/csrf');
check('visiteur : demande sans e-mail refusée', (await anonymous.call('POST', '/api/account/support/contact', { topic: 'other', subject: 'Test', text: 'x' })).status, 400);
check('visiteur : adresses de l’équipe', [helpInfo.json?.email, helpInfo.json?.contactEmail].filter(Boolean).length, helpInfo.json?.emailActive ? 2 : 0);
if (helpInfo.json?.emailActive) {
  // Codes by e-mail. The addresses are reserved ones (example.com): no account is made and nothing is sent.
  const nobody = `personne-${Math.random().toString(36).slice(2, 10)}@example.com`;
  const typed = `essai-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;
  const refused = await anonymous.call('POST', '/api/account/auth/register', { displayName: 'Essai', email: nobody, password: typed });
  check('visiteur : inscription avec une adresse d’exemple refusée', refused.status, 400, refused.json?.error);
  check('visiteur : mot de passe oublié', (await anonymous.call('POST', '/api/account/auth/password/forgot', { email: nobody })).status, 202, 'même réponse avec ou sans compte');
  const wrong = await anonymous.call('POST', '/api/account/auth/password/reset', { email: nobody, code: '000000', password: typed });
  check('visiteur : mauvais code refusé', wrong.status, 400, wrong.json?.error);
}
check('candidat : mes demandes', (await candidate.call('GET', '/api/account/support/requests')).status, 200);
check('candidat : support admin refusé', (await candidate.call('GET', '/api/account/admin/support')).status, 403);
const supportAdmin = await admin.call('GET', '/api/account/admin/support?status=open');
check('admin : demandes de support', supportAdmin.status, 200, `${supportAdmin.json?.counts?.open ?? '?'} en attente`);
const providers = await admin.call('GET', '/api/account/admin/notifications');
check('admin : envoi des notifications', providers.status, 200, `e-mail ${providers.json?.email?.effective ?? '?'}, SMS ${providers.json?.sms?.effective ?? '?'}`
  + `, ${Object.values(providers.json?.sentToday ?? {}).reduce((a, b) => a + b, 0)} / ${providers.json?.dailyLimit ?? '?'} e-mails aujourd’hui`);
for (const [what, path, type] of [['logo des e-mails', '/mail/logo.png', 'image/png'], ['logo BIMI', '/bimi.svg', 'image/svg+xml']]) {
  const r = await fetch(base + path);
  check(what, (r.headers.get('content-type') ?? '').split(';')[0], type);
}
const abroad = await candidate.call('GET', '/api/career/abroad');
check('candidat : travailler à l’étranger', abroad.status === 200 && (abroad.json?.countries ?? []).length >= 5, true,
  `${abroad.json?.countries?.length ?? '?'} pays, sources du ${abroad.json?.checked ?? '?'}`);
const france = await candidate.call('GET', '/api/career/abroad/FR');
check('candidat : liste France (sources officielles)', france.status === 200
  && (france.json?.country?.sources ?? []).every((x) => x.url.startsWith('https://')), true);
check('candidat : pays inconnu', (await candidate.call('GET', '/api/career/abroad/ZZ')).status, 404);
const searchAdmin = await admin.call('GET', '/api/career/admin/search');
check('admin : recherche approfondie', searchAdmin.status, 200, `${searchAdmin.json?.counts?.jobs ?? '?'} offre(s), programmation ${searchAdmin.json?.cron ?? '?'}`);
check('candidat : recherche admin refusée', (await candidate.call('GET', '/api/career/admin/search')).status, 403);
const careerFigures = await admin.call('GET', '/api/career/admin/overview');
check('admin : chiffres de career', careerFigures.status, 200, `${careerFigures.json?.cvs ?? '?'} CV, ${careerFigures.json?.applications ?? '?'} candidature(s)`);

// « Mes 8 dernières semaines »: the candidate's own figures, counted by career
const myStats = await candidate.call('GET', '/api/career/stats');
check('candidat : mes chiffres', myStats.status === 200 && (myStats.json?.weeks ?? []).length === 8, true,
  `${myStats.json?.total ?? '?'} candidature(s), ${myStats.json?.sent ?? '?'} envoyée(s)`);

// Plans: billing off, everyone on Free; the limits are counted by ai, on the server.
const plans = await candidate.call('GET', '/api/account/plans');
check('candidat : forfaits', plans.status, 200, `forfait ${plans.json?.current ?? '?'}, paiement ${plans.json?.billingEnabled ? 'ACTIF' : 'désactivé'}`);
check('candidat : forfait Gratuit, paiement désactivé', plans.json?.current === 'free' && plans.json?.billingEnabled === false, true);
const usage = await candidate.call('GET', '/api/ai/usage/me');
check('candidat : utilisation de l’IA', usage.status, 200,
  (usage.json?.windows ?? []).map((w) => `${w.key === 'day' ? 'jour' : 'semaine'} ${w.percent} %`).join(', '));
check('candidat : utilisation sans détail (budget en %)', !!usage.json && !('meters' in usage.json) && (usage.json.windows ?? []).length === 2, true);
check('candidat : forfaits admin refusés', (await candidate.call('GET', '/api/account/admin/plans')).status, 403);
const adminPlans = await admin.call('GET', '/api/account/admin/plans');
check('admin : forfaits', adminPlans.status, 200, (adminPlans.json?.plans ?? []).map((p) => `${p.code} ${p.status}`).join(', '));
// Only while billing is off: then the server refuses, and nothing changes.
if (adminPlans.json?.billingEnabled === false) {
  check('admin : Pro ne s’active pas (paiement désactivé)', (await admin.call('PUT', '/api/account/admin/plans/pro', { status: 'active' })).status, 409);
}
const planCosts = await admin.call('GET', '/api/ai/admin/usage/plans');
check('admin : coût par forfait', planCosts.status, 200, `${planCosts.json?.plans?.length ?? '?'} forfait(s)`);
const call = await candidate.call('POST', '/api/ai/voice/sessions', { mode: 'own' });
check('candidat : appel vocal ouvert', [200, 429].includes(call.status), true, call.status === 200 ? `${Math.round(call.json.grantedSeconds / 60)} min accordées` : 'limite atteinte');
if (call.status === 200) {
  check('candidat : battement', (await candidate.call('POST', `/api/ai/voice/sessions/${call.json.id}/beat`, {})).status, 200);
  const ended = await candidate.call('POST', `/api/ai/voice/sessions/${call.json.id}/end`, { reason: 'done' });
  check('candidat : appel fermé', ended.status === 200 && ended.json?.stop === true, true, `${ended.json?.usedSeconds ?? '?'} s comptées`);
}

check('coach : déconnexion', (await coach.call('POST', '/api/account/auth/logout')).status, 204);
check('coach : /me après déconnexion', (await coach.call('GET', '/api/account/me')).status, 401);

console.table(rows);
process.exit(failed ? 1 : 0);
