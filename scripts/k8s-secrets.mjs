// Turns .env into the Kubernetes Secrets of the local cluster (kubectl apply from stdin).
// Prints only the names kubectl reports, never a value. Refuses any context but docker-desktop
// unless KUBE_CONTEXT names another one on purpose.
// Usage: node scripts/k8s-secrets.mjs            every Secret
//        node scripts/k8s-secrets.mjs data ci    only the Secrets of these namespaces
//        node scripts/k8s-secrets.mjs ai-env     only this Secret
import { spawnSync } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const envPath = join(root, '.env');
if (!existsSync(envPath)) throw new Error('.env is missing: run node scripts/make-env.mjs');

const env = new Map();
for (const line of readFileSync(envPath, 'utf8').split(/\r?\n/)) {
  const m = /^([A-Z0-9_]+)=(.*)$/.exec(line);
  if (m) env.set(m[1], m[2]);
}
const need = (key) => {
  const value = env.get(key);
  if (!value) throw new Error(`${key} is empty in .env (node scripts/make-env.mjs)`);
  return value;
};
const optional = (key) => env.get(key) ?? '';

const secret = (namespace, name, stringData, type = 'Opaque') => ({
  apiVersion: 'v1',
  kind: 'Secret',
  metadata: { name, namespace, labels: { 'app.kubernetes.io/part-of': 'nextrole' } },
  type,
  stringData,
});

const SERVICES = ['account', 'ai', 'coach', 'career'];

// CloudNativePG reads the role passwords from basic-auth Secrets next to the cluster.
const pgRoles = SERVICES.flatMap((s) => ['owner', 'app'].map((kind) =>
  secret('data', `pg-${s}-${kind}`, { username: `${s}_${kind}`, password: need(`PG_${s.toUpperCase()}_${kind.toUpperCase()}_PASSWORD`) },
    'kubernetes.io/basic-auth')));

// RabbitMQ: users and permissions loaded at boot. A service may only touch nextrole.events* and its own queues.
const rabbitHash = (password) => {
  const salt = randomBytes(4);
  const hash = createHash('sha256').update(Buffer.concat([salt, Buffer.from(password, 'utf8')])).digest();
  return Buffer.concat([salt, hash]).toString('base64');
};
const rabbitUser = (name, password, tags = []) => ({
  name, password_hash: rabbitHash(password), hashing_algorithm: 'rabbit_password_hashing_sha256', tags,
});
const own = (s) => `^(nextrole\\.events.*|${s}\\.events.*)$`;
const definitions = {
  vhosts: [{ name: '/' }],
  users: [
    rabbitUser('admin', need('RABBITMQ_ADMIN_PASSWORD'), ['administrator']),
    ...SERVICES.map((s) => rabbitUser(s, need(`RABBITMQ_${s.toUpperCase()}_PASSWORD`))),
  ],
  permissions: [
    { user: 'admin', vhost: '/', configure: '.*', write: '.*', read: '.*' },
    ...SERVICES.map((s) => ({ user: s, vhost: '/', configure: own(s), write: own(s), read: own(s) })),
  ],
};
const rabbitConf = [
  'load_definitions = /etc/rabbitmq/definitions.json',
  'vm_memory_high_watermark.absolute = 300MiB',
  'disk_free_limit.absolute = 100MB',
  '',
].join('\n');

const db = (s) => ({
  DB_PASSWORD: need(`PG_${s.toUpperCase()}_APP_PASSWORD`),
  DB_OWNER_PASSWORD: need(`PG_${s.toUpperCase()}_OWNER_PASSWORD`),
});
const rabbit = (s) => ({ SPRING_RABBITMQ_USERNAME: s, SPRING_RABBITMQ_PASSWORD: need(`RABBITMQ_${s.toUpperCase()}_PASSWORD`) });

const items = [
  ...pgRoles,
  secret('data', 'rabbitmq-config', { 'nextrole.conf': rabbitConf, 'definitions.json': JSON.stringify(definitions, null, 2) }),
  secret('nextrole', 'account-env', {
    ...db('account'),
    ...rabbit('account'),
    INTERNAL_API_KEY: need('INTERNAL_API_KEY'),
    JWT_PRIVATE_KEY: need('JWT_PRIVATE_KEY'),
    JWT_PUBLIC_KEY: need('JWT_PUBLIC_KEY'),
    KONNECT_BASE_URL: optional('KONNECT_BASE_URL'),
    KONNECT_API_KEY: optional('KONNECT_API_KEY'),
    KONNECT_WALLET_ID: optional('KONNECT_WALLET_ID'),
    SEED_ACCOUNTS: optional('SEED_ACCOUNTS') || 'false',
    SEED_ADMIN_EMAIL: optional('SEED_ADMIN_EMAIL'),
    SEED_ADMIN_PASSWORD: optional('SEED_ADMIN_PASSWORD'),
    E2E_CANDIDATE_EMAIL: optional('E2E_CANDIDATE_EMAIL'),
    E2E_CANDIDATE_PASSWORD: optional('E2E_CANDIDATE_PASSWORD'),
    E2E_COACH_EMAIL: optional('E2E_COACH_EMAIL'),
    E2E_COACH_PASSWORD: optional('E2E_COACH_PASSWORD'),
    GOOGLE_CLIENT_ID: optional('GOOGLE_CLIENT_ID'),
    GOOGLE_CLIENT_SECRET: optional('GOOGLE_CLIENT_SECRET'),
    // Seals the Gmail access people give. Changing it disconnects every Gmail.
    MAIL_TOKEN_KEY: optional('MAIL_TOKEN_KEY'),
    GITHUB_CLIENT_ID: optional('GITHUB_CLIENT_ID'),
    GITHUB_CLIENT_SECRET: optional('GITHUB_CLIENT_SECRET'),
    MICROSOFT_CLIENT_ID: optional('MICROSOFT_CLIENT_ID'),
    MICROSOFT_CLIENT_SECRET: optional('MICROSOFT_CLIENT_SECRET'),
    // nextrole's own e-mails (codes, notifications, support). Empty provider: nothing leaves.
    NOTIFY_EMAIL_PROVIDER: optional('NOTIFY_EMAIL_PROVIDER'),
    NOTIFY_EMAIL_FROM: optional('NOTIFY_EMAIL_FROM'),
    BREVO_API_KEY: optional('BREVO_API_KEY'),
    SUPPORT_EMAIL: optional('SUPPORT_EMAIL'),
    CONTACT_EMAIL: optional('CONTACT_EMAIL'),
    NOTIFY_DAILY_LIMIT: optional('NOTIFY_DAILY_LIMIT') || '300',
    VERIFY_EMAIL: optional('VERIFY_EMAIL') || 'true',
  }),
  secret('nextrole', 'gateway-env', { INTERNAL_API_KEY: need('INTERNAL_API_KEY') }),
  secret('nextrole', 'ai-env', {
    ...db('ai'),
    ...rabbit('ai'),
    INTERNAL_API_KEY: need('INTERNAL_API_KEY'),
    KEY_ENCRYPTION_KEY: need('KEY_ENCRYPTION_KEY'),
    NVIDIA_API_KEY: optional('NVIDIA_API_KEY'),
    NVIDIA_BASE_URL: optional('NVIDIA_BASE_URL'),
    NVIDIA_MODEL: optional('NVIDIA_MODEL'),
    AZURE_SPEECH_KEY: optional('AZURE_SPEECH_KEY'),
    AZURE_SPEECH_REGION: optional('AZURE_SPEECH_REGION'),
    GEMINI_API_KEY: optional('GEMINI_API_KEY'),
  }),
  secret('nextrole', 'coach-env', { ...db('coach'), ...rabbit('coach'), INTERNAL_API_KEY: need('INTERNAL_API_KEY') }),
  secret('nextrole', 'career-env', {
    ...db('career'),
    ...rabbit('career'),
    INTERNAL_API_KEY: need('INTERNAL_API_KEY'),
    APIFY_TOKEN: optional('APIFY_TOKEN'),
    // The web search for the companies' addresses for applications. Without a key: off.
    CAREER_WEB_SEARCH: optional('TAVILY_API_KEY') ? 'tavily' : '',
    CAREER_WEB_SEARCH_KEY: optional('TAVILY_API_KEY'),
    // Reading candidates' public GitHub projects: 5 000 requests an hour instead of 60.
    GITHUB_CLIENT_ID: optional('GITHUB_CLIENT_ID'),
    GITHUB_CLIENT_SECRET: optional('GITHUB_CLIENT_SECRET'),
    GITHUB_TOKEN: optional('GITHUB_TOKEN'),
  }),
  secret('ci', 'jenkins-admin', { 'jenkins-admin-user': 'admin', 'jenkins-admin-password': need('JENKINS_ADMIN_PASSWORD') }),
];

const only = process.argv.slice(2);
// Servers only (the local cluster has no monitoring namespace): asked for by name.
if (only.includes('monitoring')) {
  items.push(secret('monitoring', 'grafana-admin', { 'admin-user': 'admin', 'admin-password': need('GRAFANA_ADMIN_PASSWORD') }));
}
const selected = only.length ? items.filter((s) => only.includes(s.metadata.namespace) || only.includes(s.metadata.name)) : items;
const context = process.env.KUBE_CONTEXT || 'docker-desktop';
const kubectl = process.env.KUBECTL || 'kubectl';
const result = spawnSync(kubectl, ['--context', context, 'apply', '-f', '-'], {
  input: JSON.stringify({ apiVersion: 'v1', kind: 'List', items: selected }),
  stdio: ['pipe', 'inherit', 'inherit'],
});
process.exit(result.status ?? 1);
