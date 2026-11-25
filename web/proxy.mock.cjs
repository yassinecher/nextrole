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
      if (req.method !== 'GET') return undefined;
      if (req.url.startsWith('/api/account/me')) {
        const role = (/mockrole=(\w+)/.exec(req.headers.cookie || '') || [])[1] || 'candidate';
        return json(res, { id: '00000000-0000-0000-0000-000000000001', email: 'demo@nextrole.test', displayName: 'Compte de démo', role, locale: 'fr', hasPassword: true });
      }
      if (req.url === '/api/career/interview') return json(res, INTERVIEW);
      if (req.url === '/api/career/profile') return json(res, PROFILE);
      return undefined;
    },
  },
};
