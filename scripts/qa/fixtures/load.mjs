// 仅由 load_test.py 在内部网络启动，无外部目标参数。
import assert from 'node:assert/strict';
import http from 'node:http';
import { setTimeout as sleep } from 'node:timers/promises';

const password = 'Offline-manager-2026';
const agent = new http.Agent({ keepAlive: true, maxSockets: 256 });
const report = value => console.log(JSON.stringify(value));
const batch = (n, fn) => Promise.all(Array.from({ length: n }, (_, i) => fn(i)));

function call(path, body, cookie, allowed = [200]) {
  return new Promise((resolve, reject) => {
    const headers = { 'Content-Type': 'application/json', Origin: 'http://api:8080' };
    if (cookie) headers.Cookie = cookie;
    const req = http.request({ hostname: 'api', port: 8080, path, agent, headers,
      method: body ? 'POST' : 'GET', signal: AbortSignal.timeout(15000) }, res => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', chunk => { text += chunk; });
      res.on('error', reject);
      res.on('end', () => {
        if (!allowed.includes(res.statusCode)) return reject(new Error(path + ' HTTP ' + res.statusCode));
        try {
          resolve({ data: JSON.parse(text), code: res.statusCode, cookie: res.headers['set-cookie']?.[0].split(';')[0] });
        } catch (error) { reject(error); }
      });
    });
    req.on('error', reject);
    req.end(body && JSON.stringify(body));
  });
}

async function bootstrap() {
  for (let n = 0; n < 120; n++) {
    const ready = await call('/health/ready').catch(() => null);
    if (ready?.data.status === 'ready') {
      await call('/auth/bootstrap', { username: 'load_mgr0', display_name: 'Manager',
        organization_name: 'Load test', password, accept_privacy: true });
      return;
    }
    await sleep(1000);
  }
  throw new Error('readiness timeout');
}

const registration = i => ({ name: 'tester' + i, contact: 'test' + i + '@example.invalid', extra: {},
  request_id: 'request-' + i, cancellation_token: 'receipt-'.repeat(5) + i });

async function race(cookie, churn) {
  let mismatches = 0, snapshots = 0;
  const observe = (iterations = 12) => batch(6, async () => {
    for (let i = 0; i < iterations; i++) {
      const { data } = await call('/activities/race/form-stats', null, cookie);
      const count = data.registrations.filter(row => row.status === 'active').length;
      snapshots++;
      if (count !== data.count || count !== data.settings.registration_count ||
          32 - count !== data.settings.remaining) mismatches++;
    }
  });
  const submit = i => call('/forms/race/registrations', registration(i), null, [200, 409]);
  const [entries] = await Promise.all([batch(128, submit), observe()]);
  const winners = entries.map((e, i) => ({ ...e, i })).filter(e => e.code === 200);
  assert.equal(winners.length, 32);
  const replay = await batch(64, () => submit(winners[0].i));
  assert.ok(replay.every(e => e.data.idempotent && e.data.registration_id === winners[0].data.registration_id));
  const [cancellations] = await Promise.all([batch(64, i => {
    const item = winners[i % 32].data;
    return call('/forms/race/registrations/' + item.registration_id + '/cancel',
      { cancellation_token: item.cancellation_token });
  }), observe()]);
  for (let i = 0; i < winners.length; i++) {
    const pair = [cancellations[i], cancellations[i + winners.length]];
    assert.deepEqual(pair.map(e => e.data.idempotent).sort(), [false, true]);
  }
  if (churn) {
    // 少量写者交替报名、撤销，让统计查询在两次提交之间反复取样。
    await Promise.all([observe(60), batch(4, async worker => {
      for (let i = 0; i < 24; i++) {
        const request = registration('flip-' + worker + '-' + i);
        const { data } = await call('/forms/race/registrations', request);
        const result = await call('/forms/race/registrations/' + data.registration_id + '/cancel',
          { cancellation_token: request.cancellation_token });
        assert.equal(result.data.idempotent, false);
      }
    })]);
  }
  assert.equal((await call('/public/forms/race')).data.registration_count, 0);
  report({ race: { winners: winners.length, snapshots, mismatches } });
}

async function createReceipt(churn) {
  // 同时首次提交相同请求，覆盖预查落空、等待行锁后再次命中回执的路径。
  const request = registration('repeat');
  const attempts = await batch(churn ? 64 : 1, () => call('/forms/large/registrations', request));
  const id = attempts[0].data.registration_id;
  assert.ok(Number.isSafeInteger(id) && id > 0);
  assert.ok(attempts.every(({data}) => data.registration_id === id && data.status === 'active' &&
    data.cancellation_token === request.cancellation_token));
  const replays = attempts.filter(({data}) => data.idempotent === true).length;
  assert.equal(replays, attempts.length - 1);
  if (churn) report({ concurrentSubmit: { attempts: attempts.length, created: 1, replays } });
  return id;
}

function metrics(times) {
  times.sort((a,b) => a - b);
  const quantile = q => Math.round(times[Math.ceil(q * times.length) - 1] * 10) / 10;
  return { count: times.length, p50: quantile(.5), p95: quantile(.95), p99: quantile(.99), max: quantile(1) };
}

async function phase(name, concurrency, seconds, cookies, receipt, rate = 0) {
  const times = { dashboard: [], notifications: [], form: [], replay: [] };
  const errors = {};
  const dispatchLag = [];
  const start = performance.now();
  let recent = [];
  const timer = setInterval(() => {
    if (recent.length) report({ window: name, elapsed: Math.round((performance.now() - start) / 1000), ...metrics(recent) });
    recent = [];
  }, 15000);
  const steps = ['dashboard','notifications','form','replay','form','notifications','dashboard','form','notifications','dashboard'];
  await batch(concurrency, async worker => {
    let i = worker;
    let slot = worker;
    while (rate ? slot < seconds * rate : performance.now() - start < seconds * 1000) {
      if (rate) {
        const due = start + slot * 1000 / rate;
        const delay = due - performance.now();
        if (delay > 0) await sleep(delay);
        dispatchLag.push(Math.max(0, performance.now() - due));
        slot += concurrency;
      }
      const step = steps[i++ % steps.length];
      const user = worker % cookies.length;
      const t = performance.now();
      try {
        if (step === 'dashboard') {
          const { data } = await call('/portal/dashboard', null, cookies[user]);
          assert.ok(data.classes.length === 8 && data.todos.length === 80 &&
            data.classes.every(c => c.member_count === 25) &&
            data.todos.every(row => row.done_count === 5 && row.total_count === 25));
        } else if (step === 'notifications') {
          const { data } = await call('/notifications', null, cookies[user]);
          assert.ok(data.notifications.length === 100 && data.notifications[0].content === 'load_mgr' + user + ':120');
        } else if (step === 'form') {
          const { data } = await call('/public/forms/large');
          assert.ok(data.registration_count === 10001 && data.remaining === 9999);
        } else {
          const { data } = await call('/forms/large/registrations', registration('repeat'));
          assert.ok(data.idempotent && data.registration_id === receipt);
        }
        const ms = performance.now() - t;
        times[step].push(ms);
        recent.push(ms);
      } catch (error) {
        const key = step + ' ' + error.message.slice(0, 90);
        errors[key] = (errors[key] ?? 0) + 1;
        await sleep(100);
      }
    }
  });
  clearInterval(timer);
  const elapsed = (performance.now() - start) / 1000;
  const all = Object.values(times).flat();
  report({ phase: name, concurrency, seconds, elapsed, rps: +(all.length / elapsed).toFixed(2),
    ...(rate ? { targetRps: rate, dispatchLag: metrics(dispatchLag) } : {}),
    ...metrics(all), errors, routes: Object.fromEntries(Object.entries(times).map(([k,v]) => [k,metrics(v)])) });
}

if (process.argv[2] === 'init') {
  await bootstrap();
} else {
  const login = i => call('/auth/login', { username: 'load_mgr' + i, password });
  const cookies = [];
  for (let i = 0; i < 8; i++) cookies.push((await login(i)).cookie);
  assert.ok(cookies.every(Boolean));
  const churn = process.argv.includes('--churn');
  await race(cookies[0], churn);
  const receipt = await createReceipt(churn);
  for (const [name, clients, seconds, rate] of JSON.parse(process.argv[2])) {
    await phase(name, clients, seconds, cookies, receipt, rate);
  }
  // 最后集中登录，以免连接池阻塞使其他场景无法执行。
  const start = performance.now();
  const logins = await batch(8, i => login(i).then(r => r.cookie ? 'ok' : 'no cookie',
    e => e.code || e.message));
  report({ logins, loginMs: Math.round(performance.now() - start) });
}
agent.destroy();
