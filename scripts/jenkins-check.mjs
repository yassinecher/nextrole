// Reads the nextrole job of the local Jenkins (http://jenkins.localhost:3400) through its API, signed in
// with the admin account of .env. Prints branches, results and log tails: never a password or a cookie.
// Usage: node scripts/jenkins-check.mjs            branches and the last branch scan
//        node scripts/jenkins-check.mjs lint       checks the Jenkinsfile's syntax
//        node scripts/jenkins-check.mjs scan       scans the branches now
//        node scripts/jenkins-check.mjs log [main] [lines]   end of the last build's log
import http from 'node:http';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const env = new Map();
for (const line of readFileSync(join(root, '.env'), 'utf8').split(/\r?\n/)) {
  const m = /^([A-Z0-9_]+)=(.*)$/.exec(line);
  if (m) env.set(m[1], m[2]);
}
const auth = 'Basic ' + Buffer.from(`admin:${env.get('JENKINS_ADMIN_PASSWORD') ?? ''}`).toString('base64');
let cookie = '';

// Traefik answers on port 3400 and picks Jenkins by its host name
const call = (method, path, body, headers = {}) =>
  new Promise((resolve, reject) => {
    const req = http.request(
      {
        host: '127.0.0.1',
        port: 3400,
        method,
        path,
        headers: { Host: 'jenkins.localhost:3400', Authorization: auth, ...(cookie ? { Cookie: cookie } : {}), ...headers },
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          const set = res.headers['set-cookie'];
          if (set) cookie = set.map((c) => c.split(';')[0]).join('; ');
          resolve({ status: res.statusCode, text: Buffer.concat(chunks).toString('utf8') });
        });
      },
    );
    req.on('error', reject);
    if (body) req.write(body);
    req.end();
  });

const crumb = async () => {
  const res = await call('GET', '/crumbIssuer/api/json');
  if (res.status !== 200) throw new Error(`crumb: HTTP ${res.status}`);
  const { crumbRequestField, crumb: value } = JSON.parse(res.text);
  return { [crumbRequestField]: value };
};
const tail = (text, n) => text.trimEnd().split(/\r?\n/).slice(-n).join('\n');

const [command = 'status', arg1, arg2] = process.argv.slice(2);
if (command === 'lint') {
  const body = new URLSearchParams({ jenkinsfile: readFileSync(join(root, 'Jenkinsfile'), 'utf8') }).toString();
  const res = await call('POST', '/pipeline-model-converter/validate', body, {
    ...(await crumb()),
    'Content-Type': 'application/x-www-form-urlencoded',
  });
  console.log(`HTTP ${res.status}: ${res.text.trim()}`);
  process.exit(res.status === 200 && /successfully validated/i.test(res.text) ? 0 : 1);
} else if (command === 'scan') {
  const res = await call('POST', '/job/nextrole/build?delay=0', undefined, await crumb());
  console.log(`scan requested: HTTP ${res.status}`);
} else if (command === 'log') {
  const branch = encodeURIComponent(arg1 || 'main');
  const res = await call('GET', `/job/nextrole/job/${branch}/lastBuild/consoleText`);
  console.log(res.status === 200 ? tail(res.text, Number(arg2) || 60) : `HTTP ${res.status}`);
} else {
  const tree = 'jobs[name,color,lastBuild[number,result,building,duration]]';
  const job = await call('GET', `/job/nextrole/api/json?tree=${encodeURIComponent(tree)}`);
  if (job.status !== 200) {
    console.log(`job nextrole: HTTP ${job.status}`);
    process.exit(1);
  }
  const rows = JSON.parse(job.text).jobs.map((j) => ({
    branche: j.name,
    build: j.lastBuild?.number ?? '-',
    résultat: j.lastBuild ? (j.lastBuild.building ? 'en cours' : j.lastBuild.result) : '-',
    durée: j.lastBuild?.duration ? `${Math.round(j.lastBuild.duration / 1000)} s` : '-',
  }));
  if (rows.length) console.table(rows);
  else console.log('Aucune branche pour le moment (dépôt sans commit ?)');
  const scan = await call('GET', '/job/nextrole/indexing/consoleText');
  console.log(`--- dernier scan des branches (HTTP ${scan.status})\n${tail(scan.text, 8)}`);
}
