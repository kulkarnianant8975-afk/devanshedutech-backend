#!/usr/bin/env node
/**
 * Load test for the student portal: many students sign in, start the same test at the same
 * instant, save answers, send heartbeats and submit.
 *
 * It only ever talks to the address you give it, and it refuses anything that is not this
 * machine unless --allow-remote is passed. It needs the synthetic students the demo data
 * writes when PORTAL_DEMO_LOAD_STUDENTS is set. See loadtest/README.md.
 *
 *   node loadtest/portal-load.mjs --students 30
 *   node loadtest/portal-load.mjs --students 150 --saves 20 --think 1000
 *   node loadtest/portal-load.mjs --students 12 --labs        (code runs through the runner)
 */
const args = Object.fromEntries(process.argv.slice(2).map((a, i, all) => a.startsWith('--')
  ? [a.slice(2), all[i + 1] && !all[i + 1].startsWith('--') ? all[i + 1] : true] : []).filter(x => x.length));
const BASE = String(args.base || 'http://localhost:8080').replace(/\/$/, '');
const STUDENTS = Number(args.students || 30);
const SAVES = Number(args.saves || 15);
const THINK = Number(args.think || 1000);
const LABS = !!args.labs;
const TEST_TITLE = String(args.test || (LABS ? 'Lab practice: sum and totals' : 'Practice: lists and strings'));
const COURSE = String(args.course || 'demo-python-course');
const FIRST_PASSWORD = 'student123', PASSWORD = 'load-pass-123';

if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(BASE) && !args['allow-remote']) {
  console.error(`Refusing to load ${BASE}: this is not the local machine. Pass --allow-remote only for a server you own and have warned.`);
  process.exit(2);
}

const sleep = ms => new Promise(r => setTimeout(r, ms));
const samples = new Map();   // operation -> latencies of successful calls
const failures = new Map();  // "operation status code" -> count
const record = (op, ms) => { if (!samples.has(op)) samples.set(op, []); samples.get(op).push(ms); };
const fail = (op, what) => failures.set(`${op}: ${what}`, (failures.get(`${op}: ${what}`) || 0) + 1);

class Student {
  constructor(n) { this.mobile = String(9100000000 + n); this.cookies = new Map(); this.revisions = new Map(); }

  async call(op, method, path, body, headers = {}, quiet = false) {
    const h = { ...headers, cookie: [...this.cookies].map(([k, v]) => `${k}=${v}`).join('; ') };
    if (body !== undefined) h['content-type'] = 'application/json';
    if (method !== 'GET' && this.cookies.has('XSRF-TOKEN')) h['x-xsrf-token'] = this.cookies.get('XSRF-TOKEN');
    const started = performance.now();
    let res, data = null;
    try {
      res = await fetch(BASE + '/api' + path, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body) });
      for (const c of res.headers.getSetCookie?.() ?? []) {
        const [pair] = c.split(';'); const i = pair.indexOf('=');
        this.cookies.set(pair.slice(0, i), pair.slice(i + 1));
      }
      const text = await res.text();
      try { data = text ? JSON.parse(text) : null; } catch { data = text; }
    } catch (e) {
      fail(op, 'no reply (' + (e.cause?.code || e.message) + ')');
      return { ok: false, status: 0, data: null };
    }
    const ms = performance.now() - started;
    if (res.ok) record(op, ms); else if (!quiet) fail(op, `${res.status}${data?.code ? ' ' + data.code : ''}`);
    return { ok: res.ok, status: res.status, data };
  }

  async signIn() {
    // On a first run the student still has the one-time password, so this first try is expected to be refused.
    let r = await this.call('sign in', 'POST', '/auth/student/login', { identifier: this.mobile, password: PASSWORD }, {}, true);
    if (!r.ok) r = await this.call('sign in', 'POST', '/auth/student/login', { identifier: this.mobile, password: FIRST_PASSWORD });
    // Told to wait a minute: do what a student would, and try again. The refusal stays in the report.
    for (let i = 0; i < 3 && r.status === 429; i++) {
      await sleep(61_000);
      r = await this.call('sign in', 'POST', '/auth/student/login', { identifier: this.mobile, password: PASSWORD }, {}, true);
      if (!r.ok && r.status !== 429) r = await this.call('sign in', 'POST', '/auth/student/login', { identifier: this.mobile, password: FIRST_PASSWORD });
    }
    if (!r.ok) return false;
    const me = await this.call('who am I', 'GET', '/portal/me');
    if (me.data?.mustChangePassword) await this.call('first password', 'POST', '/portal/password', { current: FIRST_PASSWORD, next: PASSWORD });
    return me.ok;
  }

  async findTest() {
    await this.call('dashboard', 'GET', '/portal/dashboard');
    const c = await this.call('course page', 'GET', `/portal/courses/${COURSE}`);
    const t = c.data?.series?.flatMap(s => s.tests).find(x => x.title === TEST_TITLE);
    if (!t) return null;
    await this.call('test details', 'GET', `/portal/tests/${t.id}`);
    return t.id;
  }

  answerFor(q, i) {
    if (q.type === 'SINGLE_CHOICE') return { selected: [q.body.options[i % q.body.options.length].id] };
    if (q.type === 'MULTIPLE_CHOICE') return { selected: [q.body.options[0].id, q.body.options[1 + (i % (q.body.options.length - 1))].id].sort() };
    if (q.type === 'NUMERIC') return { value: String(i) };
    return { text: 'answer ' + i + ' ' + 'x'.repeat(200) };
  }

  async sit(testId) {
    const started = await this.call('start test', 'POST', `/portal/tests/${testId}/attempts`, { takeover: true });
    if (!started.ok) return false;
    const paper = started.data, lease = { 'x-attempt-lease': paper.lease }, id = paper.attemptId;
    const questions = paper.sections.flatMap(s => s.questions);
    for (const [qid, a] of Object.entries(paper.answers || {})) this.revisions.set(qid, a.revision);
    await this.call('section focus', 'POST', `/portal/attempts/${id}/sections/${paper.sections[0].id}/focus`, {}, lease);

    if (LABS) {
      const q = questions.find(x => x.type === 'CODING');
      if (!q) { fail('code run', 'no coding question on this test'); return false; }
      for (let i = 0; i < Math.min(SAVES, 3); i++) {
        await this.call('code run', 'POST', `/portal/attempts/${id}/questions/${q.id}/run`,
          { language: 'python', source: 'n = int(input())\nprint(n * (n + 1) // 2)\n', stdin: '10\n' }, lease);
        await sleep(THINK * (0.5 + Math.random()));
      }
    } else {
      for (let i = 1; i <= SAVES; i++) {
        await sleep(THINK * (0.5 + Math.random()));
        const q = questions[i % questions.length];
        const revision = (this.revisions.get(q.id) || 0) + 1;
        this.revisions.set(q.id, revision);
        const r = await this.call('autosave', 'PUT', `/portal/attempts/${id}/answers`,
          { items: [{ questionId: q.id, revision, response: this.answerFor(q, i), flagged: false, visited: true }] }, lease);
        if (r.ok && r.data.saved.some(s => !s.accepted)) fail('autosave', 'not accepted');
        if (i % 5 === 0) await this.call('heartbeat', 'POST', `/portal/attempts/${id}/heartbeat`, {}, lease);
        if (i === 7) await this.call('integrity event', 'POST', `/portal/attempts/${id}/events`, { type: 'WINDOW_BLUR' }, lease);
      }
    }
    const done = await this.call('submit', 'POST', `/portal/attempts/${id}/submit`, {}, lease);
    if (!done.ok || !done.data?.receiptId) { if (done.ok) fail('submit', 'no receipt'); return false; }
    const result = await this.call('result', 'GET', `/portal/attempts/${id}/result`);
    return result.ok;
  }
}

const pct = (sorted, p) => sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * p))];

const main = async () => {
  console.log(`${STUDENTS} students against ${BASE} · test "${TEST_TITLE}" · ${LABS ? 'code runs' : SAVES + ' saves each, about ' + THINK + ' ms apart'}`);
  const students = Array.from({ length: STUDENTS }, (_, i) => new Student(i + 1));

  let t0 = performance.now();
  const signedIn = await Promise.all(students.map(s => s.signIn()));
  const ready = students.filter((_, i) => signedIn[i]);
  console.log(`signed in: ${ready.length} of ${STUDENTS} in ${((performance.now() - t0) / 1000).toFixed(1)} s`);
  if (ready.length === 0) { report(); process.exit(1); }

  const testIds = await Promise.all(ready.map(s => s.findTest()));
  if (!testIds[0]) { console.error(`No test called "${TEST_TITLE}" for these students.`); process.exit(1); }

  // Everyone presses Start in the same instant: the hardest moment of a real exam.
  t0 = performance.now();
  const finished = await Promise.all(ready.map((s, i) => s.sit(testIds[i])));
  const seconds = (performance.now() - t0) / 1000;
  const ok = finished.filter(Boolean).length;
  const calls = [...samples.values()].reduce((n, a) => n + a.length, 0);
  console.log(`completed start-to-result: ${ok} of ${ready.length} in ${seconds.toFixed(1)} s (${(calls / seconds).toFixed(0)} requests a second overall)`);
  report();
  process.exit(ok === ready.length && failures.size === 0 ? 0 : 1);
};

function report() {
  console.log('\noperation            calls    median     p95       p99       slowest');
  for (const [op, list] of samples) {
    const s = [...list].sort((a, b) => a - b);
    console.log(`${op.padEnd(20)} ${String(s.length).padStart(5)}  ${pct(s, 0.5).toFixed(0).padStart(6)} ms ${pct(s, 0.95).toFixed(0).padStart(6)} ms ${pct(s, 0.99).toFixed(0).padStart(6)} ms ${s[s.length - 1].toFixed(0).padStart(7)} ms`);
  }
  console.log(failures.size ? '\nrefused or failed:' : '\nrefused or failed: none');
  for (const [what, n] of failures) console.log(`  ${String(n).padStart(5)}  ${what}`);
}

main();
