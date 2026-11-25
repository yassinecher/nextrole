// Layout checks only (ng serve on 4301): a fake signed-in user for /api/account/me, with the role
// from the « mockrole » cookie (candidate, coach, admin). Every other call goes to the local
// cluster and answers 401, so the pages show their error states. No real account is used.
module.exports = {
  '/api': {
    target: 'http://localhost:3400',
    secure: false,
    changeOrigin: true,
    bypass(req, res) {
      if (req.url.startsWith('/api/account/me') && req.method === 'GET') {
        const role = (/mockrole=(\w+)/.exec(req.headers.cookie || '') || [])[1] || 'candidate';
        res.setHeader('Content-Type', 'application/json');
        res.end(JSON.stringify({ id: '00000000-0000-0000-0000-000000000001', email: 'demo@nextrole.test', displayName: 'Compte de démo', role, locale: 'fr', hasPassword: true }));
        return false;
      }
      return undefined;
    },
  },
};
