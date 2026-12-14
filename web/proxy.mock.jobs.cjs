// « Mes métiers », « Candidatures automatiques » and the contact of an offer (layout only, see proxy.mock.cjs). The cookie
// mockauto=new shows a person who starts: nothing analysed, nothing prepared. mockprofile=full shows a filled profile.
const id = (kind, n) => `${kind}0000000-0000-4000-9000-${String(n).padStart(12, '0')}`;
const NOW = Date.now();
const at = (hours) => new Date(NOW + hours * 3_600_000).toISOString();
const day = (back) => new Date(NOW - back * 86_400_000).toISOString().slice(0, 10);

// ------------------------------------------------------------------ the experience, company and freelance apart

const TOTAL = { development: 8, company: 0.5, freelance: 7.5, internshipMonths: 6, toConfirm: 0, elsewhere: 0, software: true };
const COMPARED = { asked: 5, where: 'company', level: 'partly', credited: 5, total: TOTAL,
  note: 'L’offre demande 5 ans en entreprise. Vous avez 8 ans de développement, dont 7,5 ans en freelance et 6 mois en entreprise. Dites-le tel quel : certains employeurs acceptent une solide expérience en freelance.' };

// ------------------------------------------------------------------ « Mes métiers »

const need = (name, core, by, offers) => ({ name, core, by, offers });
const fit = (score, level, needs, years, yearsAsked) => ({ score, level, core: needs.filter((n) => n.core).length, coreShown: needs.filter((n) => n.core && n.by).length,
  useful: needs.filter((n) => !n.core).length, usefulShown: needs.filter((n) => !n.core && n.by).length, years, yearsAsked, needs,
  experience: yearsAsked > 1 ? { ...COMPARED, asked: yearsAsked, where: 'unsaid', level: 'ok', note: 'Vos 8 ans de développement couvrent les ' + yearsAsked + ' ans demandés. Précisez que la plupart sont en freelance.' } : null });
const ref = (n, title, company) => ({ id: id('c', n), title, company, source: 'Keejob', url: 'https://example.com/' + n });
const PROGRESS = { learnDone: 1, learn: 4, certificationsDone: 0, certifications: 2, projectsDone: 1, projects: 2, interviewKnown: 3, interview: 10, percent: 38 };
const card = (n, title, o) => ({ id: id('d', n), title, source: 'ai', status: 'proposed', idea: false, why: '', keywords: [], offers: 0, examples: [], experience: '', next: [],
  weeks: 0, planned: false, progress: null, ...o });
const PATHS = [
  card(1, 'Développeur full-stack Java / Angular', { status: 'chosen', planned: true, progress: { ...PROGRESS, percent: 72, interviewKnown: 8 },
    why: 'Vos deux projets réunissent Spring Boot et Angular, avec une base PostgreSQL.', keywords: ['Full Stack Developer', 'Ingénieur full-stack', 'Développeur JEE Angular'],
    fit: fit(88, 'ready', [need('Java', true, 'Java 21', 31), need('Spring Boot', true, 'Spring Boot', 24), need('Angular', true, 'Angular', 22), need('SQL', true, 'PostgreSQL', 19),
      need('Docker', false, 'Docker', 14), need('Kafka', false, null, 6)], 1, 2), offers: 24, examples: [ref(1, 'Développeur Java Angular', 'Entreprise Exemple'), ref(2, 'Full Stack Developer', 'Société Démonstration')],
    experience: 'Un stage et deux projets complets.', next: ['Lead technique', 'Architecte logiciel'], weeks: 2 }),
  card(2, 'Développeur backend Java', { why: 'Vos API Spring Boot, vos tests et votre base de données suffisent pour un premier poste.', keywords: ['Backend Developer', 'Ingénieur Java'],
    fit: fit(81, 'ready', [need('Java', true, 'Java 21', 31), need('Spring Boot', true, 'Spring Boot', 24), need('SQL', true, 'PostgreSQL', 19), need('Hibernate', false, null, 11)], 1, 2),
    offers: 17, examples: [ref(3, 'Ingénieur Java', 'Studio Exemple')], experience: 'Un stage suffit pour un poste junior.', next: ['Architecte logiciel'], weeks: 2 }),
  card(3, 'Ingénieur DevOps', { status: 'chosen', planned: true, progress: PROGRESS, why: 'Vous déployez déjà vos projets avec Docker et Jenkins : c’est la base de ce métier.', keywords: ['DevOps Engineer', 'Ingénieur CI/CD'],
    fit: fit(58, 'prepare', [need('Docker', true, 'Docker', 18), need('Linux', true, null, 16), need('Kubernetes', true, 'Kubernetes (projet)', 15), need('Terraform', true, null, 9), need('Jenkins', false, 'Jenkins', 12),
      need('Ansible', false, null, 7)], 0.5, 2), offers: 9, examples: [ref(4, 'DevOps Engineer', 'Atelier Exemple')], experience: 'Un projet déployé de bout en bout aide beaucoup.', next: ['Ingénieur cloud', 'Ingénieur SRE'], weeks: 10 }),
  card(4, 'Ingénieur QA automatisation', { idea: true, why: 'Vous écrivez des tests JUnit et Cypress dans vos projets : peu de candidats y pensent.', keywords: ['QA Automation Engineer', 'Testeur logiciel'],
    fit: fit(66, 'minor', [need('Tests automatisés', true, 'JUnit', 8), need('Selenium', true, null, 6), need('Java', false, 'Java 21', 5)], 0.5, 1), offers: 6, examples: [], experience: 'Un projet de tests suffit pour commencer.', next: ['QA Lead'], weeks: 4 }),
  card(5, 'Ingénieur machine learning', { why: 'Votre école vous a donné les bases de maths. Les offres demandent aussi des projets de modèles.', keywords: ['Machine Learning Engineer', 'Data Scientist'],
    fit: fit(31, 'long_term', [need('Python', true, 'Python', 12), need('Scikit-learn', true, null, 8), need('TensorFlow ou PyTorch', true, null, 8), need('Statistiques', true, null, 5)], 0, 2), offers: 4, examples: [],
    experience: 'Deux projets de modèles, du jeu de données au déploiement.', next: ['Ingénieur MLOps'], weeks: 26 }),
  card(6, 'Consultant technique', { status: 'hidden', why: 'Vous expliquez bien vos projets.', fit: fit(44, 'prepare', [need('Communication', true, 'exposés', 3), need('SQL', true, 'PostgreSQL', 3)], 0, 2), weeks: 8 }),
];
const QUESTIONS = [
  { id: id('e', 1), pathId: id('d', 5), question: 'Avez-vous déjà entraîné un modèle de machine learning, même pour un cours ?', why: 'Votre CV cite Python, mais aucun projet de modèle.', kind: 'experience', status: 'open', answer: null, improved: null, adds: null, ask: 'Dites le sujet, les données et les outils.' },
  { id: id('e', 3), pathId: id('d', 1), question: 'Avez-vous développé une application avec Next.js ? Dans quel projet ?', why: 'Votre CV ne cite pas Next.js.', kind: 'experience', status: 'answered',
    answer: 'I developed a complete platform using Next.js, Spring Boot, PostgreSQL and Docker for a client.', improved: 'J’ai développé une plateforme complète avec Next.js, Spring Boot, PostgreSQL et Docker.',
    adds: { entries: [{ kind: 'project', type: 'client', typeSure: true, title: 'Plateforme web avec Next.js et Spring Boot', org: '', dates: '', text: 'Une plateforme complète, avec connexion et rôles.',
      bullets: ['Développé l’interface avec Next.js', 'Sécurisé les accès par rôle', 'Déployé la plateforme avec Docker'], tools: ['Next.js', 'Spring Boot', 'PostgreSQL', 'Docker'], repo: 'https://github.com/lina-dev/plateforme' }],
      skills: [{ name: 'Next.js', evidence: 'plateforme web' }, { name: 'Docker', evidence: 'déploiement' }] }, ask: '',
    steps: [{ kind: 'repo', question: 'Avez-vous un dépôt GitHub public pour ce projet ? Nous le lisons pour mieux décrire ce que vous avez fait.', choices: [], answer: 'https://github.com/lina-dev/plateforme', skipped: false },
      { kind: 'part', question: 'Ce dépôt a 3 contributeurs. Qu’avez-vous fait vous-même ?', choices: [], answer: null, skipped: false }],
    repo: { url: 'https://github.com/lina-dev/plateforme', name: 'plateforme', owner: 'lina-dev', mine: true, contributors: 3, share: 62, fork: false, architecture: 'Une interface Next.js et une API Spring Boot, chacune dans un conteneur.',
      technologies: ['Next.js', 'Spring Boot', 'PostgreSQL', 'Docker', 'Keycloak'], features: [{ text: 'Connexion et rôles', file: 'api/src/main/java/app/SecurityConfig.java' }, { text: 'Tableau de bord', file: 'web/app/dashboard/page.tsx' }],
      planned: ['Paiement en ligne'], practices: ['Tests automatisés', 'Intégration continue'], note: null } },
  { id: id('e', 2), pathId: id('d', 3), question: 'Avez-vous déjà administré un serveur Linux ?', why: '16 offres sur 18 le demandent, votre CV ne le dit pas.', kind: 'skill', status: 'open', answer: 'oui j’ai un vps avec k3s', improved: 'J’administre un serveur Linux (Ubuntu) sur lequel tourne un cluster k3s avec mes projets.',
    adds: { skills: [{ name: 'Linux', evidence: 'un serveur avec k3s' }, { name: 'k3s', evidence: 'mes projets y tournent' }] }, ask: '' },
];
const res1 = { id: 'linux-journey', title: 'Linux Journey', by: 'Linux Journey', url: 'https://linuxjourney.com', skills: ['Linux'], lang: 'en', kind: 'course', checkedOn: '2026-12-14' };
const CERT = { id: 'cka', name: 'Certified Kubernetes Administrator (CKA)', issuer: 'Linux Foundation', kind: 'certification', kindLabel: 'Certification', skills: ['Kubernetes', 'Linux'], level: 'Intermédiaire', prep: '8 semaines',
  price: '445 $', free: false, url: 'https://training.linuxfoundation.org', checkedOn: '2026-12-14', note: 'Examen pratique en ligne.' };
const step = (n, stage, kind, title, o) => ({ id: id('f', n), stage, kind, title, essential: true, status: 'todo', profileStatus: null, doneAt: null, detail: {}, resources: [], certification: null, proposal: null, ...o });
const STEPS = [
  step(1, 2, 'learn', 'Linux en ligne de commande', { status: 'done', doneAt: at(-100), detail: { goal: 'Se déplacer, lire les journaux, gérer un service.', weeks: 2, skills: ['Linux'], offers: 16, offersOf: 18 }, resources: [res1] }),
  step(2, 2, 'learn', 'Décrire une infrastructure avec Terraform', { status: 'doing', detail: { goal: 'Créer et détruire un serveur avec un fichier.', weeks: 2, skills: ['Terraform'], offers: 9, offersOf: 18 },
    resources: [{ ...res1, id: 'tf', title: 'Get started with Terraform', by: 'HashiCorp', url: 'https://developer.hashicorp.com/terraform/tutorials', skills: ['Terraform'] }] }),
  step(3, 3, 'certification', CERT.name, { essential: false, detail: { why: '15 offres sur 18 demandent Kubernetes.', skills: ['Kubernetes'], offers: 15, offersOf: 18 }, certification: CERT }),
  step(4, 4, 'project', 'Déployer une application avec une chaîne complète', { status: 'doing', detail: { goal: 'Du commit au serveur, sans étape manuelle.', result: 'Un dépôt public avec sa chaîne et son README.', weeks: 3, skills: ['Docker', 'Jenkins', 'Kubernetes'],
    build: [{ text: 'Écrire le Dockerfile de l’application', done: true }, { text: 'Lancer les tests à chaque commit', done: true }, { text: 'Déployer sur un cluster k3s', done: false }, { text: 'Ajouter une alerte quand le site tombe', done: false }] } }),
  step(5, 5, 'cv', 'Adapter le CV à ce métier', {}), step(6, 6, 'interview', 'Préparer l’entretien technique', {}), step(7, 7, 'apply', 'Postuler aux offres', {}),
];
const iq = (n, kind, skill, question, mark = null) => ({ n, kind, skill, question, why: 'Cette question revient dans les offres de ce métier.', mark,
  answer: 'Commencez par dire ce que fait une image, puis un conteneur. Donnez un exemple tiré de votre projet : l’image du back-end, lancée deux fois derrière un équilibreur de charge.' });
const INTERVIEW_Q = { madeAt: at(-30), questions: [iq(1, 'technical', 'Docker', 'Quelle est la différence entre une image et un conteneur ?', 'known'), iq(2, 'scenario', 'Linux', 'Un serveur ne répond plus. Que regardez-vous d’abord ?', 'review'),
  iq(3, 'coding', 'Terraform', 'Écrivez un fichier Terraform qui crée un serveur et ouvre le port 443.'), iq(4, 'architecture', 'Kubernetes', 'Comment mettre à jour une application sans coupure ?'),
  iq(5, 'behavioural', 'Équipe', 'Racontez une panne que vous avez réglée avec quelqu’un d’autre.')] };
const board = (n) => (n ? { analysedAt: null, stale: false, empty: false, paths: [], questions: [] } : { analysedAt: at(-30), stale: true, empty: false, paths: PATHS, questions: QUESTIONS });
const detail = (p) => ({ path: p, steps: p.planned ? STEPS : [], scores: p.planned ? [[42, 41], [30, 44], [18, 49], [9, 55], [0, p.fit.score]].map(([b, score]) => ({ day: day(b), score, readiness: p.fit.level })) : [],
  interview: p.planned ? INTERVIEW_Q : null, weak: p.planned ? [{ skill: 'Linux', resources: [res1] }] : [], questions: QUESTIONS.filter((q) => q.pathId === p.id) });

// ------------------------------------------------------------------ « Candidatures automatiques »

const LETTER = 'Madame, Monsieur,\n\nVous cherchez un développeur Java et Angular pour votre équipe produit. J’ai construit deux applications avec ces outils pendant mon projet de fin d’études, de la base de données à l’écran.\n\n'
  + 'Dans la première, j’ai écrit les API avec Spring Boot et les tests avec JUnit. Dans la seconde, j’ai refait l’interface avec Angular.\n\nJe serais heureux d’en parler avec vous.\n\nCordialement,\nCompte de démo';
const item = (n, o) => ({ type: 'offer', id: id('a', n), jobId: id('c', n), applicationId: id('b', n), channel: 'mail', title: 'Développeur Java', company: 'Entreprise Exemple', url: 'https://example.com/' + n,
  to: 'recrutement@example.com', subject: 'Candidature : Développeur Java', body: 'Bonjour,\n\nJe vous écris pour votre offre de Développeur Java. Vous trouverez mon CV et ma lettre en pièces jointes.\n\nCordialement,\nCompte de démo',
  letter: LETTER, checkWords: [], score: 82, fit: { why: 'Vous montrez Java, Spring Boot et Angular, les trois outils du poste.', matched: ['Java', 'Spring Boot', 'Angular'], missing: ['Kafka'] },
  contact: { source: 'offer', url: 'https://example.com/' + n, kind: 'recruitment', status: 'published', foundAt: at(-30) }, status: 'review', error: null, createdAt: at(-6), approvedAt: null, sendAt: null, sentAt: null, bounced: [], ...o });
const AUTO = {
  running: false,
  items: [
    item(1, { fit: { why: 'Vous montrez Java, Spring Boot et Angular, les trois outils du poste.', matched: ['Java', 'Spring Boot', 'Angular'], missing: ['Kafka'], experience: COMPARED } }),
    item(11, { type: 'spontaneous', jobId: null, title: 'Ingénieur full-stack', company: 'Vermeg', url: 'https://example.com', to: 'recrutement@example.com', subject: 'Candidature spontanée – Ingénieur full-stack', score: null,
      fit: { why: 'Elle développe des logiciels pour les banques avec Java et Angular, que vous utilisez dans vos projets.', matched: ['Java', 'Angular', 'PostgreSQL'], missing: [] },
      contact: { source: 'web', url: 'https://example.com/annuaire', kind: 'recruitment', status: 'to_check', foundAt: at(-3) }, error: 'check_address' }),
    item(2, { title: 'Ingénieur logiciel full-stack (Spring Boot, Angular, PostgreSQL)', company: 'Société Démonstration', to: 'contact@example.com', score: 74, checkWords: ['Kubernetes', 'anglais courant'], error: 'check_address',
      contact: { source: 'site', url: 'https://example.com/contact', kind: 'general', status: 'to_check', foundAt: at(-6), others: [{ email: 'jobs@example.com', kind: 'recruitment', status: 'to_check', url: 'https://example.com/jobs' }] } }),
    item(3, { channel: 'site', title: 'Développeur web confirmé', company: 'Agence Test', to: null, subject: null, body: LETTER, letter: null, contact: null, score: 61 }),
    item(4, { title: 'Développeur back-end', company: 'Studio Exemple', to: 'rh@example.com', score: 78 }),
    item(5, { title: 'Développeur Angular', company: 'Atelier Exemple', status: 'failed', error: 'gmail_unavailable' }),
    item(6, { title: 'Ingénieur Java', company: 'Maison Exemple', status: 'planned', approvedAt: at(-2), sendAt: at(20.3) }),
    item(7, { title: 'Développeur Spring Boot', company: 'Groupe Exemple', status: 'planned', approvedAt: at(-2), sendAt: at(22.1) }),
    item(8, { title: 'Analyste développeur', company: 'Cabinet Exemple', status: 'sent', sentAt: at(-27) }),
    item(9, { title: 'Intégrateur web', company: 'Agence Test', channel: 'site', to: null, status: 'skipped' }),
  ],
  settings: { enabled: true, mode: 'review', perDay: 3, hour: 7, zone: 'tunisia', withoutEmail: true, keywords: ['Ingénieur logiciel'], cities: ['Tunis'], contracts: ['cdi'], lang: 'offer', excluded: ['Commercial'], modes: [], hours: 'full',
    fromHour: 9, toHour: 17, days: [1, 2, 3, 4, 5], timezone: 'Africa/Tunis', perCompany: 3, cvMode: 'tailored', report: true, spontaneous: true },
  pdf: null,
};
const left = (n, title, company, reason, text, score = null) => ({ jobId: id('9', n), title, company, location: 'Tunis', url: 'https://example.com/l' + n, source: n % 2 ? 'Keejob' : 'TunisieTravail', reason, detail: text, score, at: at(-6) });
let LEFT = [left(1, 'Stage PFE développement web', 'Entreprise Exemple', 'student', 'L’offre est un stage.'), left(2, 'Architecte Java senior', 'Société Démonstration', 'years', 'L’offre demande 8 ans, vous en montrez 1.', 52),
  left(3, 'Développeur Java', 'Entreprise Exemple', 'company', '3 postes plus proches de votre profil chez cette entreprise.', 70), left(4, 'Développeur Java', 'Entreprise Exemple', 'duplicate', 'Vous avez déjà postulé à ce poste sur Keejob.'),
  left(5, 'Développeur PHP Symfony', 'Agence Test', 'skills', 'Il vous manque PHP et Symfony, indispensables ici.', 24)];
const RUN = { status: 'done', judged: 84, offers: 4, review: 3, site: 1, planned: 0, failed: 0, left: 12, spontaneous: 1 };
const RUNS = [{ id: id('8', 1), byPerson: false, startedAt: at(-6), endedAt: at(-5.9), result: RUN }, { id: id('8', 2), byPerson: true, startedAt: at(-30), endedAt: at(-29.9), result: { status: 'stopped', reason: 'ai_unavailable', judged: 20, offers: 1, left: 4 } }];
const SENT = [0, 0, 2, 0, 0, 1, 3, 2, 0, 0, 0, 0, 2, 3, 1, 0, 0, 0, 1, 2, 3, 0, 0, 0, 3, 2, 1, 0];
const overview = (n) => ({ prepared: n ? 0 : 41, waiting: 5, planned: n ? 0 : 2, sent: n ? 0 : 26, failed: n ? 0 : 1, skipped: 4, answers: n ? 0 : 6, interviews: n ? 0 : 2, judged: n ? 0 : 1240, left: 180,
  next: n ? null : { title: 'Ingénieur Java', company: 'Maison Exemple', at: at(20.3) }, days: SENT.map((sent, i) => ({ day: day(27 - i), sent: n ? 0 : sent })),
  contacted: n ? [] : [{ key: 'cabinet exemple', name: 'Cabinet Exemple', positions: 1, titles: 'Analyste développeur', emails: 'rh@example.com', lastAt: at(-27), answered: false },
    { key: 'societe demonstration', name: 'Société Démonstration', positions: 2, titles: 'Développeur Java, Développeur Angular', emails: 'contact@example.com', lastAt: at(-120), answered: true }] });
const view = (n) => {
  const s = n ? { ...AUTO.settings, enabled: false, keywords: [], cities: [], contracts: [], excluded: [], hours: 'any' } : AUTO.settings;
  const jobs = n ? [] : PATHS.filter((p) => p.status === 'chosen').map((p) => ({ id: p.id, title: p.title, keywords: p.keywords }));
  return { settings: s, cvPdf: AUTO.pdf, gmail: { available: true, connected: !n, broken: false, sentToday: n ? 0 : 1, dailyLimit: 20 },
    missing: [...(n ? ['gmail'] : []), ...(s.cvMode === 'file' && !AUTO.pdf ? ['cv_pdf'] : []), ...(s.keywords.length || jobs.length ? [] : ['keywords'])], running: AUTO.running, lastRunAt: n ? null : at(-6), lastResult: n ? null : RUN,
    nextRunAt: s.enabled ? at(18) : null, waiting: n ? 0 : 5, planned: n ? 0 : 2, suggested: { keywords: ['Développeur full-stack'], cities: ['Tunis'] }, jobs };
};

// ------------------------------------------------------------------ the contact of an offer

const CONTACT = { company: 'Vermeg', named: true, site: 'https://example.com', siteSource: 'keejob', status: null, checkedAt: null, contacts: [], best: null };
const FOUND = { ...CONTACT, status: 'found', checkedAt: at(0), best: 'recrutement@example.com', contacts: [
  { email: 'recrutement@example.com', kind: 'recruitment', source: 'site', sourceUrl: 'https://example.com/carrieres', status: 'published', foundAt: at(0) },
  { email: 'contact@example.com', kind: 'general', source: 'site', sourceUrl: 'https://example.com/contact', status: 'to_check', foundAt: at(0) }] };
let contact = CONTACT;

// ------------------------------------------------------------------ the file of a company, and « Candidature spontanée »

const FILE = { slug: 'vermeg', name: 'Vermeg', site: 'https://example.com', siteSource: 'keejob', status: 'found', checkedAt: at(-30), industry: 'Logiciels pour les banques et les assurances',
  about: 'L’entreprise édite des logiciels de gestion pour les banques, les assurances et les gestionnaires d’actifs, avec des équipes à Tunis et en Europe.', technologies: ['Java', 'Spring Boot', 'Angular', 'Oracle', 'Kubernetes'],
  shown: ['Java', 'Spring Boot', 'Angular'], roles: ['Développeur Java', 'Ingénieur QA', 'Consultant fonctionnel'], readAt: at(-30),
  contacts: [...FOUND.contacts, { email: 'rh@example.com', kind: 'recruitment', source: 'web', sourceUrl: 'https://example.com/annuaire', status: 'to_check', foundAt: at(-30) }],
  history: [{ id: id('b', 8), title: 'Analyste développeur', type: 'offer', stage: 'sent', sentAt: day(200), createdAt: at(-4820) }], lastContact: day(200),
  spontaneous: { possible: true, reason: 'ok', text: 'Elle travaille avec Java, Spring Boot et Angular, que vous montrez dans vos projets.', title: 'Développeur full-stack Java / Angular',
    titles: ['Développeur full-stack Java / Angular', 'Développeur backend Java'], jobId: null } };
const REDTIC = { ...FILE, slug: 'red-tic', name: 'RED TIC', industry: null, about: null, technologies: [], shown: [], roles: [], contacts: [], history: [], lastContact: null, status: 'no_address', readAt: null,
  spontaneous: { possible: false, reason: 'no_address', text: 'Cette entreprise ne publie aucune adresse pour les candidatures.', title: 'Développeur backend Java', titles: ['Développeur backend Java'], jobId: null } };

// ------------------------------------------------------------------ the questions of one offer, and the filled profile

const OFFER_Q = { asked: true, stale: true, experience: COMPARED, needs: [{ name: '.NET', level: 'missing', by: null }, { name: 'Microservices', level: 'named', by: 'Microservices' }, { name: 'Kubernetes', level: 'missing', by: null },
  { name: 'Docker', level: 'shown', by: 'Docker' }, { name: 'Azure', level: 'missing', by: null }, { name: 'CI/CD', level: 'shown', by: 'Jenkins' }],
  questions: [{ id: id('e', 9), pathId: null, applicationId: id('b', 1), need: 'Microservices', question: 'Dans quel projet avez-vous découpé une application en microservices, et comment communiquaient-ils ?', why: 'Le titre du poste le dit, votre CV le cite sans dire où.',
    kind: 'experience', status: 'open', answer: null, improved: null, adds: null, ask: '', steps: [] }] };
const entry = (n, kind, type, title, org, dates, o = {}) => ({ id: id('7', n), kind, type, typeSure: true, confirmed: true, title, org, place: '', dates, text: '', bullets: [], tools: [], source: 'cv', ...o });
const FULL = { completion: 85, onboardingDoneAt: at(-500), updatedAt: at(-2), doc: { target: 'Développeur full-stack', alsoOpen: 'Backend Java', city: 'Tunis', available: 'Dès maintenant', priorities: '', workModes: ['hybrid', 'remote'], contracts: ['cdi'],
  keywords: ['Développeur full-stack'], countries: ['TN'], skills: ['Java', 'Spring Boot', 'Angular', 'Docker'].map((name) => ({ name, group: '', evidence: '', onCv: true, source: 'cv', confirmed: false })), languages: [{ name: 'Français', level: 'fluent' }],
  links: [], quotes: [], checks: [], entries: [
    entry(1, 'job', 'freelance', 'Développeur full-stack indépendant', '', '2018 – 2026', { bullets: ['Développé des applications web pour des clients', 'Déployé et maintenu chaque application'], tools: ['Java', 'Angular', 'Docker'], confirmed: false }),
    entry(2, 'job', 'employment', 'Développeur', 'Entreprise Exemple', '2023', { typeSure: false, confirmed: false }),
    entry(3, 'job', 'internship', 'Stage de fin d’études', 'Société Démonstration', '2026', { bullets: ['Développé un module de suivi'] }),
    entry(4, 'project', 'client', 'Plateforme de gestion pour une clinique', 'Clinique Exemple', '2024', { source: 'answer', repo: 'https://github.com/lina-dev/plateforme', bullets: ['Développé l’interface avec Next.js', 'Sécurisé les accès par rôle'], tools: ['Next.js', 'Spring Boot'],
      earlier: [{ title: 'Plateforme clinique', org: '', dates: '2024', text: 'Une application de gestion.', bullets: [], tools: ['Spring Boot'], source: 'cv', by: 'answer', at: at(-40) }] }),
    entry(5, 'project', '', 'Application de stock', '', '2022', { typeSure: false, confirmed: false }),
    entry(6, 'education', 'diploma', 'Ingénieur en informatique', 'ESPRIT', '2021 – 2026')] } };
const OVERVIEW = () => ({ experience: TOTAL, experienceText: '', sections: {}, skills: 4, skillsShown: 3, sources: { cv: 8, said: 2, github: 1, confirmed: 5, toConfirm: 6 },
  repositories: [{ name: 'plateforme', owner: 'lina-dev', url: 'https://github.com/lina-dev/plateforme', technologies: ['Next.js', 'Spring Boot', 'Docker'], own: true, contributors: 3, readAt: at(-20) }],
  jobs: PATHS.filter((p) => p.status === 'chosen').map((p) => ({ id: p.id, title: p.title, score: p.fit.score, readiness: p.fit.level, known: p.progress.interviewKnown, asked: 10, review: ['Linux'] })), questions: 2, hasCv: true });

const body = (req) => new Promise((done) => { let t = ''; req.on('data', (c) => (t += c)).on('end', () => { try { done(JSON.parse(t || '{}')); } catch { done({}); } }); });
const wait = (ms) => new Promise((done) => setTimeout(done, ms));

/** Answers what it knows; undefined lets the next mock look. */
module.exports = (req, res, json) => {
  const fresh = /mockauto=new/.test(req.headers.cookie || '');
  const url = req.url.split('?')[0];
  if (/^\/api\/career\/search\/[^/]+\/contact$/.test(url)) {
    if (req.method === 'GET') return json(res, contact);
    contact = FOUND;
    return wait(900).then(() => json(res, contact));
  }
  if (url === '/api/career/profile/overview') return json(res, OVERVIEW());
  if (url === '/api/career/profile' && /mockprofile=full/.test(req.headers.cookie || '')) {
    if (req.method !== 'PUT') return json(res, FULL);
    return body(req).then((b) => json(res, Object.assign(FULL, { doc: b })));
  }
  if (/^\/api\/career\/applications\/[^/]+\/questions$/.test(url)) return json(res, OFFER_Q);
  if (/^\/api\/career\/search\/[^/]+\/contact$/.test(url)) return wait(300).then(() => json(res, {
    company: 'RED TIC', named: true, site: 'https://example.com', siteSource: null, status: 'no_address', checkedAt: new Date().toISOString(), contacts: [], best: null }));
  if (url === '/api/career/search' || url === '/api/career/search/companies') {
    const job = { id: 'a0000000-0000-4000-9000-000000000001', title: 'Développeur Java / Angular', company: 'Vermeg', location: 'Tunis', url: 'https://example.com', source: 'Keejob',
      contract: 'cdi', remote: false, postedAt: new Date().toISOString(), description: 'Java, Spring Boot, Angular.', zone: 'tunisia', employmentType: 'CDI', foundAt: new Date().toISOString(), contracts: ['cdi'], links: [], score: 78,
      matched: ['Java', 'Angular'], missing: ['Kafka'], facts: null, applicationId: null };
    return json(res, url.endsWith('companies')
      ? { total: 1, lastRun: null, items: [{ name: 'Vermeg', slug: 'vermeg', location: 'Tunis', zone: 'tunisia', offers: 1, bestScore: 78, top: [job] }] }
      : { total: 1, keywords: ['Java'], lastRun: new Date().toISOString(), items: [job] });
  }
  if (url.startsWith('/api/career/companies/')) {
    const [, , , , slug, action] = url.split('/');
    if (slug === 'look') return body(req).then((b) => wait(700).then(() => json(res, /vermeg/i.test(b.name) ? FILE : REDTIC)));
    if (action === 'write') return wait(900).then(() => json(res, AUTO.items[1]));
    if (slug === 'vermeg') return json(res, FILE);
    if (slug === 'red-tic') return json(res, REDTIC);
    res.statusCode = 404;
    return json(res, { error: 'not_found' });
  }
  if (url.startsWith('/api/career/paths')) {
    const [, , , , key, part, sub] = url.split('/');
    if (key === 'questions') {
      const q = QUESTIONS.find((x) => x.id === part);
      if (sub === 'answer') return body(req).then((b) => wait(600).then(() => json(res, Object.assign(q, { answer: b.answer, improved: 'J’ai entraîné un modèle de classification avec Scikit-learn pour un cours.', adds: { skills: [{ name: 'Scikit-learn', evidence: 'un projet de cours' }] } }))));
      if (sub === 'follow' && q) {
        return body(req).then((b) => { const s = q.steps.find((x) => !x.answer && !x.skipped); if (s) Object.assign(s, b.answer ? { answer: b.answer } : { skipped: true }); return json(res, q); });
      }
      if (q) QUESTIONS.splice(QUESTIONS.indexOf(q), 1);
      return json(res, sub === 'keep' ? { questions: QUESTIONS, inCv: true, title: q?.adds?.entries?.[0]?.title ?? null } : QUESTIONS);
    }
    const path = PATHS.find((p) => p.id === key);
    if (!path) return json(res, board(req.method === 'GET' && fresh));
    if (req.method === 'DELETE') { res.statusCode = 204; res.end(); return false; }
    if (part === 'plan') Object.assign(path, { planned: true, status: 'chosen', progress: PROGRESS });
    if (req.method === 'PATCH' || part) {
      return body(req).then((b) => {
        const s = STEPS.find((x) => x.id === sub);
        if (s && b.status) s.status = b.status;
        if (s && b.piece != null) s.detail.build[b.piece].done = b.done;
        if (part === 'interview' && b.question) INTERVIEW_Q.questions.find((x) => x.n === b.question).mark = b.mark || null;
        if (!part) return json(res, Object.assign(path, { status: b.status }));
        return json(res, detail(path));
      });
    }
    return json(res, detail(path));
  }
  if (!url.startsWith('/api/career/auto-apply')) return undefined;
  const [, , , , part, key, action] = url.split('/');
  const found = AUTO.items.find((x) => x.id === key);
  if (part === 'items' && key === 'approve') return body(req).then((b) => json(res, AUTO.items.filter((x) => b.ids.includes(x.id)).map((x, i) => Object.assign(x, { status: 'planned', sendAt: at(21 + i * 1.7) }))));
  if (part === 'items' && found) {
    if (req.method === 'PUT') return body(req).then((b) => json(res, Object.assign(found, b)));
    if (action === 'address') return body(req).then((b) => wait(700).then(() => json(res, Object.assign(found, { channel: 'mail', to: b.email, subject: 'Candidature : ' + found.title, letter: LETTER, contact: { source: 'person' } }))));
    if (action === 'remake') return wait(900).then(() => json(res, Object.assign(found, { status: 'review' })));
    if (req.method !== 'POST') return undefined;
    return json(res, Object.assign(found, { error: null }, { skip: { status: 'skipped' }, approve: { status: 'planned', sendAt: at(21) }, hold: { status: 'review', sendAt: null } }[action] ?? { status: 'sent', sentAt: at(0) }));
  }
  if (part === 'items') return json(res, fresh ? [] : AUTO.items);
  if (part === 'left') return json(res, LEFT);
  if (part === 'runs') return json(res, fresh ? [] : RUNS);
  if (part === 'overview') return json(res, overview(fresh));
  if (part === 'offers') {
    const o = LEFT.find((x) => x.jobId === key);
    LEFT = LEFT.filter((x) => x !== o);
    AUTO.items = [item(10, { title: o?.title ?? 'Développeur Angular confirmé', company: o?.company ?? 'Vermeg' }), ...AUTO.items];
    return wait(700).then(() => json(res, AUTO.items[0]));
  }
  if (part === 'run') {
    AUTO.running = true;
    setTimeout(() => (AUTO.running = false), 9000);
  }
  if (req.method === 'PUT') return body(req).then((b) => { AUTO.settings = b; return json(res, view(fresh)); });
  return json(res, view(fresh));
};
