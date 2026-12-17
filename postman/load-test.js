// Gate 3: 50 CCU for 10 minutes, error rate < 0.1%, p95 < 1.5s. Read-only, run against a local dev backend.
import http from 'k6/http';
import crypto from 'k6/crypto';
import { check, sleep, fail } from 'k6';

const BASE = __ENV.BASE_URL || 'http://127.0.0.1:8080/api/v1';
const PASSWORD = 'MediQ@1234';
const TOTP_SECRET = __ENV.TOTP_SECRET || 'MEDIQDEVADMINTOTPKEY234567ABCDEF';
const DOCTOR_ID = '00000000-0000-4000-8000-000000000002';
const JSON_HEADERS = { headers: { 'Content-Type': 'application/json' } };

export const options = {
  stages: [
    { duration: '30s', target: 50 },
    { duration: __ENV.HOLD || '10m', target: 50 },
    { duration: '10s', target: 0 },
  ],
  thresholds: {
    http_req_failed: ['rate<0.001'],
    http_req_duration: ['p(95)<1500'],
  },
};

function post(path, body) {
  const res = http.post(`${BASE}${path}`, JSON.stringify(body), JSON_HEADERS);
  if (res.status !== 200) fail(`${path} -> ${res.status} ${res.body}`);
  return res.json();
}

function totp(secret) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const bits = secret.split('').map((c) => alphabet.indexOf(c).toString(2).padStart(5, '0')).join('');
  const key = new Uint8Array(bits.match(/.{8}/g).map((b) => parseInt(b, 2)));
  const counter = new Uint8Array(8);
  let step = Math.floor(Date.now() / 30000);
  for (let i = 7; i >= 0; i--) {
    counter[i] = step % 256;
    step = Math.floor(step / 256);
  }
  const hex = crypto.hmac('sha1', key.buffer, counter.buffer, 'hex');
  const offset = parseInt(hex.slice(-1), 16) * 2;
  const code = (parseInt(hex.substr(offset, 8), 16) & 0x7fffffff) % 1000000;
  return String(code).padStart(6, '0');
}

// Log in once: the 10 minute run stays inside the 15 minute access token lifetime.
export function setup() {
  const user = post('/auth/login', { email: 'user1@gmail.com', password: PASSWORD }).accessToken;
  let admin = post('/auth/login', { email: 'admin@mediq.health', password: PASSWORD });
  if (admin.requiresTwoFactor) {
    admin = post('/auth/2fa/verify', { challengeToken: admin.challengeToken, totpCode: totp(TOTP_SECRET) });
  }
  return { user, admin: admin.accessToken };
}

function get(name, path, token) {
  const res = http.get(`${BASE}${path}`, {
    headers: { Authorization: `Bearer ${token}` },
    tags: { name },
  });
  check(res, { [`${name} 200`]: (r) => r.status === 200 });
}

export default function (tokens) {
  get('questions', '/questions?size=20', tokens.user);
  get('articles', '/articles?size=20', tokens.user);
  get('search', `/search?q=${encodeURIComponent('tim mạch')}`, tokens.user);
  get('doctor profile', `/doctors/${DOCTOR_ID}`, tokens.user);
  get('notifications', '/notifications', tokens.user);
  // Only one admin exists, so only one virtual user acts as admin.
  if (__VU === 1) get('admin queue', '/admin/verification-requests?status=PENDING', tokens.admin);
  sleep(1 + Math.random() * 2);
}
